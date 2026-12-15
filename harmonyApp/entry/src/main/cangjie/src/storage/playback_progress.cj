package com.yfuse.harmony.entry.storage

import stdx.encoding.json.*
import com.yfuse.harmony.entry.data.*

/** Offline checkpoint keyed by both server and item; URLs and credentials never enter this file. */
public class PlaybackProgressStore {
    private let documents: StringPreferenceStore
    private var records: JsonObject = JsonObject()
    private var readable: Bool = false
    public init(documents: StringPreferenceStore) { this.documents = documents }
    public func restore(): ApiResult<Unit> {
        readable = false
        match (documents.read("playback_progress_v1")) {
            case Failure(problem) => return ApiResult<Unit>.Failure(problem)
            case Success(value) =>
                try {
                    records = JsonObject()
                    if (!value.isEmpty()) {
                        records = JsonValue.fromStr(value).asObject()
                    }
                    readable = true
                    return ApiResult<Unit>.Success(())
                } catch (_: Exception) {
                    return ApiResult<Unit>.Failure(ApiFailure(FailureKind.Decode, "播放记录读取失败，原记录已保留"))
                }
        }
    }
    private func key(serverId: String, itemId: String): String {
        return JsonString(serverId).toJsonString() + ":" + JsonString(itemId).toJsonString()
    }
    private func checkpointFor(serverId: String, itemId: String): PlaybackCheckpoint {
        let missing = PlaybackCheckpoint(-1, 0, false)
        if (!readable) { return missing }
        match (records.get(key(serverId, itemId))) {
            case None => return missing
            case Some(value) =>
                try {
                    let record = value.asObject()
                    let positionMs = match (record.get("position")) {
                        case Some(position) => position.asInt().getValue()
                        case None => -1
                    }
                    let pending = match (record.get("pending")) {
                        case Some(flag) => flag.asBool().getValue()
                        case None => false
                    }
                    let updatedAtMs = match (record.get("updatedAtMs")) {
                        case Some(value) => value.asInt().getValue()
                        case None => 0
                    }
                    return PlaybackCheckpoint(positionMs, updatedAtMs, pending)
                } catch (_: Exception) {
                    // v1 stored a number, without an upload acknowledgement.
                    try { return PlaybackCheckpoint(value.asInt().getValue(), 0, false) }
                    catch (_: Exception) { return missing }
                }
        }
    }
    public func position(serverId: String, itemId: String, remoteMs: Int64, remoteUpdatedAtMs: Int64): Int64 {
        return checkpointFor(serverId, itemId).resume(remoteMs, remoteUpdatedAtMs)
    }
    public func save(serverId: String, itemId: String, sent: PlaybackCheckpoint, confirmed!: Bool = false): ApiResult<Unit> {
        // Tabs own separate sessions over the same document. Merge into its latest contents
        // and only acknowledge the matching checkpoint, even if the player has been closed.
        match (restore()) {
            case Failure(problem) => return ApiResult<Unit>.Failure(problem)
            case Success(_) => ()
        }
        if (confirmed && !checkpointFor(serverId, itemId).acceptsReceipt(sent)) {
            return ApiResult<Unit>.Success(())
        }
        if (sent.positionMs < 0) {
            return ApiResult<Unit>.Failure(ApiFailure(FailureKind.SecureStorage, "播放记录暂时不可写入"))
        }
        let next = JsonObject()
        let identity = key(serverId, itemId)
        var count: Int64 = 0
        for ((name, value) in records.getFields()) {
            if (name != identity && count < 499) { next.put(name, value); count++ }
        }
        let checkpoint = JsonObject()
        checkpoint.put("position", JsonInt(sent.positionMs))
        checkpoint.put("pending", JsonBool(!confirmed))
        checkpoint.put("updatedAtMs", JsonInt(sent.updatedAtMs))
        next.put(identity, checkpoint)
        return match (documents.writeAndFlush("playback_progress_v1", next.toJsonString())) {
            case Failure(problem) => ApiResult<Unit>.Failure(problem)
            case Success(_) => records = next; ApiResult<Unit>.Success(())
        }
    }
}
