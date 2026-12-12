(() => {
  'use strict';

  const namespace = 'urn:x-cast:com.yfuse.output';
  const context = cast.framework.CastReceiverContext.getInstance();
  const player = context.getPlayerManager();
  let latestMediaStatus = null;

  const nullableBoolean = (value) => typeof value === 'boolean' ? value : null;

  function isMediaUrl(value) {
    if (typeof value !== 'string') return false;
    try {
      const url = new URL(value);
      return (url.protocol === 'http:' || url.protocol === 'https:') && Boolean(url.hostname);
    } catch (_) {
      return false;
    }
  }

  function deviceFacts() {
    const capabilities = context.getDeviceCapabilities() || {};
    return {
      dolbyVision: nullableBoolean(capabilities.is_dv_supported),
      dolbyAtmos: nullableBoolean(capabilities.is_dolby_atmos_supported),
    };
  }

  // Every profile is checked against the device, not only the Dolby ones: an unconditional
  // "supported" for plain HEVC/AV1/4K60 sent older Chromecasts into a black screen.
  function supportsProfile(profile) {
    if (!profile || typeof profile !== 'object') return null;
    const hasVideoCodec = typeof profile.videoCodec === 'string' && profile.videoCodec.length > 0;
    const hasAudioCodec = typeof profile.audioCodec === 'string' && profile.audioCodec.length > 0;
    let videoSupported = true;
    let audioSupported = true;
    if (hasVideoCodec) {
      videoSupported = context.canDisplayType(
        'video/mp4',
        profile.videoCodec,
        profile.width,
        profile.height,
        profile.frameRate,
      );
    } else if (profile.dolbyVision === true) {
      videoSupported = false;
    }
    if (hasAudioCodec) {
      audioSupported = context.canDisplayType('audio/mp4', profile.audioCodec);
    }
    if (profile.dolbyAtmos === true) {
      audioSupported = audioSupported && profile.audioCodec === 'ec-3';
    }
    return videoSupported && audioSupported;
  }

  function sendCapabilities(senderId, revision, profile) {
    const facts = deviceFacts();
    context.sendCustomMessage(namespace, senderId, {
      type: 'capabilities.response',
      revision,
      dolbyVisionSupported: facts.dolbyVision,
      dolbyAtmosSupported: facts.dolbyAtmos,
      requestedMediaSupported: supportsProfile(profile),
      trackSelectionSupported: true,
      queueSupported: true,
    });
  }

  function sessionSnapshot() {
    const load = currentLoadFacts();
    if (!load) return null;
    const audioManager = player.getAudioTracksManager && player.getAudioTracksManager();
    const textManager = player.getTextTracksManager && player.getTextTracksManager();
    const audio = audioManager && audioManager.getActiveTrack && audioManager.getActiveTrack();
    const text = textManager && textManager.getActiveTracks && textManager.getActiveTracks();
    const queueManager = player.getQueueManager && player.getQueueManager();
    const queueItems = queueManager && queueManager.getItems && queueManager.getItems();
    const media = player.getMediaInformation();
    const customData = media && media.customData;
    return {
      type: 'session.state',
      revision: load.revision,
      queueIndex: customData && Number(customData.yfuseQueueIndex),
      queueSize: Array.isArray(queueItems) ? queueItems.length : null,
      activeAudioTrackId: audio ? audio.trackId : null,
      activeTextTrackIds: Array.isArray(text) ? text.map((track) => track.trackId) : [],
    };
  }

  function sendSessionState(senderId) {
    const snapshot = sessionSnapshot();
    if (snapshot) context.sendCustomMessage(namespace, senderId, snapshot);
  }

  function currentLoadFacts() {
    const media = player.getMediaInformation();
    const customData = media && media.customData;
    const revision = customData && Number(customData.yfuseRevision);
    const profile = customData && customData.yfuseProfile;
    if (!Number.isSafeInteger(revision) || !profile) return null;
    return { revision, profile };
  }

  function statusForLoad(load) {
    const media = latestMediaStatus && latestMediaStatus.media;
    const customData = media && media.customData;
    const revision = customData && Number(customData.yfuseRevision);
    return Number.isSafeInteger(revision) && revision === load.revision ? latestMediaStatus : null;
  }

  function activeAtmosTrackConfirmed() {
    const audioManager = player.getAudioTracksManager && player.getAudioTracksManager();
    const active = audioManager && audioManager.getActiveTrack && audioManager.getActiveTrack();
    if (!active) return false;
    const contentType = String(active.trackContentType || '');
    const customData = active.customData || {};
    return (
      /(?:ec-3|eac3)/i.test(contentType) &&
      (
        /spatialRendering\s*=\s*true/i.test(contentType) ||
        customData.spatialRendering === true ||
        customData.dolbyAtmos === true
      )
    );
  }

  function activeDolbyVisionConfirmed(status) {
    const videoInfo = status && status.videoInfo;
    return Boolean(videoInfo && videoInfo.hdrType === cast.framework.messages.HdrType.DV);
  }

  function sendOutputReceipt(playbackConfirmed, detail) {
    const load = currentLoadFacts();
    if (!load) return;
    const status = statusForLoad(load);
    const confirmed = Boolean(
      playbackConfirmed && status && status.playerState === cast.framework.messages.PlayerState.PLAYING,
    );
    const facts = deviceFacts();
    const mediaSupported = supportsProfile(load.profile) === true;
    context.sendCustomMessage(namespace, undefined, {
      type: 'output.receipt',
      revision: load.revision,
      playbackConfirmed: confirmed,
      dolbyVisionOutput:
        confirmed &&
        mediaSupported &&
        load.profile.dolbyVision === true &&
        facts.dolbyVision === true &&
        activeDolbyVisionConfirmed(status),
      dolbyAtmosOutput:
        confirmed &&
        mediaSupported &&
        load.profile.dolbyAtmos === true &&
        facts.dolbyAtmos === true &&
        activeAtmosTrackConfirmed(),
      detail,
    });
  }

  context.addCustomMessageListener(namespace, (event) => {
    let payload = event.data;
    if (typeof payload === 'string') {
      try {
        payload = JSON.parse(payload);
      } catch (_) {
        return;
      }
    }
    if (!payload) return;
    if (payload.type === 'state.request') {
      sendSessionState(event.senderId);
      return;
    }
    if (payload.type !== 'capabilities.request') return;
    const revision = Number(payload.revision);
    if (!Number.isSafeInteger(revision)) return;
    sendCapabilities(event.senderId, revision, payload.profile);
  });

  player.addEventListener(
    cast.framework.events.EventType.PLAYING,
    () => sendOutputReceipt(true, 'Receiver PLAYING；等待/校验实际 HDR 与音轨状态'),
  );
  player.addEventListener(
    cast.framework.events.EventType.MEDIA_STATUS,
    (event) => {
      const status = event.mediaStatus;
      const media = status && status.media;
      const revision = media && media.customData && Number(media.customData.yfuseRevision);
      const load = currentLoadFacts();
      // Late events and sparse statuses cannot attest to the current load. Retain a previously
      // matched status, but never relabel an older media's evidence with the current revision.
      if (load && Number.isSafeInteger(revision) && revision === load.revision) {
        latestMediaStatus = status;
      } else {
        sendSessionState(undefined);
        return;
      }
      const playing =
        latestMediaStatus &&
        latestMediaStatus.playerState === cast.framework.messages.PlayerState.PLAYING;
      // A receipt probe that throws must not take the session-state message with it.
      if (playing) showError(null);
      try {
        sendOutputReceipt(Boolean(playing), 'Receiver MediaStatus 实际 HDR/音轨回执');
      } catch (_) {
        // Reported on the next status; the state below still goes out.
      }
      sendSessionState(undefined);
    },
  );
  // A black television is the worst possible error message. The overlay names the failure
  // the way the phone does, and clears itself the moment playback recovers.
  const showError = (detail) => {
    const overlay = document.getElementById('yfuse-error');
    if (!overlay) return;
    if (detail) {
      const text = document.getElementById('yfuse-error-detail');
      if (text) {
        text.style.whiteSpace = 'pre-line';
        text.textContent = detail;
      }
      overlay.hidden = false;
    } else {
      overlay.hidden = true;
    }
  };
  player.addEventListener(
    cast.framework.events.EventType.ERROR,
    (event) => {
      const failedMedia = event && event.media;
      const failedRevision = failedMedia && failedMedia.customData && failedMedia.customData.yfuseRevision;
      const load = currentLoadFacts();
      if (failedRevision != null && load && Number(failedRevision) !== load.revision) return;
      latestMediaStatus = null;
      const code = event && event.detailedErrorCode;
      const label = 'Receiver 报告播放错误' + (code ? '（' + code + '）' : '');
      showError('请在手机上重试或更换版本' + (code ? '\n播放失败 · 错误码 ' + code : '\n播放失败'));
      sendOutputReceipt(false, label);
    },
  );
  player.addEventListener(cast.framework.events.EventType.PLAYING, () => {
    const load = currentLoadFacts();
    if (!load || statusForLoad(load)) showError(null);
  });
  // Only media a sender can legitimately name is loaded: an absolute http(s) address. A
  // request with anything else is answered with a structured error instead of a stall.
  player.setMessageInterceptor(
    cast.framework.messages.MessageType.LOAD,
    (request) => {
      const media = request && request.media;
      const contentId = media && (media.contentUrl || media.contentId);
      if (!isMediaUrl(contentId)) {
        const error = new cast.framework.messages.ErrorData(cast.framework.messages.ErrorType.LOAD_FAILED);
        error.reason = cast.framework.messages.ErrorReason.INVALID_REQUEST;
        showError('请在手机上重试或更换版本\n手机发来的播放地址无效');
        return error;
      }
      latestMediaStatus = null;
      showError(null);
      return request;
    },
  );
  // Television captions: larger than the CAF default and outlined so they read on any picture.
  player.addEventListener(
    cast.framework.events.EventType.PLAYER_LOAD_COMPLETE,
    () => {
      try {
        const style = new cast.framework.messages.TextTrackStyle();
        style.fontScale = 1.2;
        style.edgeType = cast.framework.messages.TextTrackEdgeType.OUTLINE;
        style.edgeColor = '#000000FF';
        style.backgroundColor = '#00000066';
        player.getTextTracksManager().setTextTrackStyle(style);
      } catch (_) {
        // Older receivers without a text track manager keep the default style.
      }
    },
  );

  const options = new cast.framework.CastReceiverOptions();
  // A paused film is not an idle session; the CAF default closes it after a few minutes.
  options.maxInactivity = 3600;
  context.start(options);
})();
