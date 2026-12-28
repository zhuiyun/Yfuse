#pragma once

// Private to the macOS FFmpeg backend. The producer is the sole owner of the
// demuxer once started. Decode and presentation never hold the network lock.
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>
#include <thread>

namespace {
struct FreePacket {
    void operator()(AVPacket *p) const { av_packet_free(&p); }
};
struct FreeCodecParams {
    void operator()(AVCodecParameters *p) const { avcodec_parameters_free(&p); }
};

// Copy before starting the read thread. Demuxers can change stream metadata
// during reads, including when playback changes HLS segments.
struct MacStreamInfo {
    AVRational timeBase;
    std::unique_ptr<AVCodecParameters, FreeCodecParams> params;
    explicit MacStreamInfo(const AVStream *stream) : timeBase(stream->time_base), params(avcodec_parameters_alloc()) {
        if (params && avcodec_parameters_copy(params.get(), stream->codecpar) < 0) params.reset();
    }
};

class MacPacketReader {
    using Packet = std::unique_ptr<AVPacket, FreePacket>;
    AVFormatContext *fmt;
    const int videoIndex;
    const int64_t originUs;
    std::atomic<bool> &stop;
    std::mutex mutex;
    std::condition_variable changed;
    std::deque<Packet> packets;
    std::thread reader;
    size_t bytes = 0;
    int terminal = 0, seekStatus = 0;
    bool seeking = false;
    std::chrono::steady_clock::time_point refillStart{};
    int64_t targetUs = 0, decodedMs = 0, lastVideoMs = 0;
    bool full() const {
        return !packets.empty() && (bytes >= 24 * 1024 * 1024 || packets.size() >= 1536 ||
                                    lastVideoMs - decodedMs >= 6000);
    }

    void produce() {
        std::unique_lock<std::mutex> lock(mutex);
        while (!stop.load()) {
            changed.wait(lock, [&] { return stop.load() || seeking || (!terminal && !full()); });
            if (stop.load()) break;
            if (seeking) {
                lock.unlock();
                int result = av_seek_frame(fmt, -1, targetUs, AVSEEK_FLAG_BACKWARD);
                lock.lock();
                if (result >= 0) {
                    packets.clear();
                    bytes = 0;
                    terminal = 0;
                    decodedMs = lastVideoMs = (targetUs - originUs) / 1000;
                }
                seekStatus = result;
                seeking = false;
                changed.notify_all();
                continue;
            }
            lock.unlock();
            Packet packet(av_packet_alloc());
            int result = packet ? av_read_frame(fmt, packet.get()) : AVERROR(ENOMEM);
            lock.lock();
            if (result == AVERROR(EAGAIN)) {
                changed.wait_for(lock, std::chrono::milliseconds(5));
                continue;
            }
            if (result < 0) {
                terminal = result;
            } else {
                if (packet->stream_index == videoIndex && packet->pts != AV_NOPTS_VALUE) {
                    int64_t us = av_rescale_q(packet->pts, fmt->streams[videoIndex]->time_base, AVRational{1, AV_TIME_BASE});
                    lastVideoMs = (us - originUs) / 1000;
                }
                bytes += packet->size;
                packets.push_back(std::move(packet));
            }
            changed.notify_all();
        }
    }

public:
    MacPacketReader(AVFormatContext *source, int video, int64_t startUs, std::atomic<bool> &stopped)
        : fmt(source), videoIndex(video), originUs(startUs), stop(stopped) {}
    ~MacPacketReader() { close(); }
    void start() { reader = std::thread(&MacPacketReader::produce, this); }
    void close() {
        if (!reader.joinable()) return;
        {
            std::lock_guard<std::mutex> lock(mutex);
            stop.store(true);
            changed.notify_all();
        }
        reader.join();
    }

    int seek(int64_t us) {
        std::unique_lock<std::mutex> lock(mutex);
        targetUs = us;
        seeking = true;
        changed.notify_all();
        while (seeking && !stop.load()) changed.wait_for(lock, std::chrono::milliseconds(20));
        return stop.load() ? AVERROR_EXIT : seekStatus;
    }

    int next(AVPacket *dest, int64_t playedMs, int64_t &bufferedMs, bool refill) {
        std::unique_lock<std::mutex> lock(mutex);
        decodedMs = playedMs;
        if (!refill) refillStart = {};
        else if (refillStart == std::chrono::steady_clock::time_point{}) refillStart = std::chrono::steady_clock::now();
        changed.notify_all();
        const auto ready = [&] {
            return stop.load() || terminal || (!packets.empty() &&
                (!refill || full() || lastVideoMs - decodedMs >= 800 || packets.size() >= 96 ||
                 std::chrono::steady_clock::now() - refillStart >= std::chrono::milliseconds(800)));
        };
        if (!changed.wait_for(lock, std::chrono::milliseconds(20), ready)) return AVERROR(EAGAIN);
        if (stop.load()) return AVERROR_EXIT;
        if (packets.empty()) return terminal;
        auto &front = packets.front();
        bytes -= front->size;
        av_packet_move_ref(dest, front.get());
        packets.pop_front();
        bufferedMs = lastVideoMs;
        changed.notify_one();
        return 0;
    }
};
} // namespace
