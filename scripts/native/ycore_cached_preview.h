#pragma once

// This reader can only access playback's cached bytes. Demuxers cannot open a secondary URL.
namespace cached_preview {
constexpr int kWidth = 320;
constexpr int kHeight = 180;
constexpr int kChunk = 32768;

struct Reader {
    JNIEnv* env;
    jobject input;
    jbyteArray buffer;
    jmethodID read;
    int64_t length;
    int64_t offset = 0;
    int bytes_left = 8 * 1024 * 1024;
    std::chrono::steady_clock::time_point deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(1500);
};

inline int expired(void* opaque) {
    return std::chrono::steady_clock::now() >= static_cast<Reader*>(opaque)->deadline;
}
inline int read(void* opaque, uint8_t* dst, int size) {
    auto& r = *static_cast<Reader*>(opaque);
    if (expired(opaque) || r.bytes_left <= 0) return AVERROR_EXIT;
    const int want = std::min({size, kChunk, r.bytes_left});
    const jint n = r.env->CallIntMethod(r.input, r.read, static_cast<jlong>(r.offset), r.buffer, 0, want);
    if (r.env->ExceptionCheck()) { r.env->ExceptionClear(); return AVERROR(EIO); }
    if (n < 0) return AVERROR_EOF;
    if (n == 0 || n > want) return AVERROR(EIO);
    r.env->GetByteArrayRegion(r.buffer, 0, n, reinterpret_cast<jbyte*>(dst));
    r.offset += n;
    r.bytes_left -= n;
    return n;
}
inline int64_t seek(void* opaque, int64_t offset, int whence) {
    auto& r = *static_cast<Reader*>(opaque);
    whence &= ~AVSEEK_FORCE;
    if (whence == AVSEEK_SIZE) return r.length;
    if (whence != SEEK_SET && whence != SEEK_CUR && whence != SEEK_END) return AVERROR(EINVAL);
    const int64_t base = whence == SEEK_CUR ? r.offset : whence == SEEK_END ? r.length : 0;
    if (offset < -base || offset > r.length - base) return AVERROR(EINVAL);
    return r.offset = base + offset;
}

struct Resources {
    AVIOContext* io = nullptr;
    AVFormatContext* format = nullptr;
    AVCodecContext* decoder = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    ~Resources() {
        av_frame_free(&frame);
        av_packet_free(&packet);
        avcodec_free_context(&decoder);
        avformat_close_input(&format);
        if (io) { av_freep(&io->buffer); avio_context_free(&io); }
    }
};

inline jbyteArray scale(JNIEnv* env, AVFrame* frame) {
    if (frame->width <= 0 || frame->height <= 0) return nullptr;
    auto* scaler = sws_getContext(frame->width, frame->height, static_cast<AVPixelFormat>(frame->format),
        kWidth, kHeight, AV_PIX_FMT_RGBA, SWS_BILINEAR, nullptr, nullptr, nullptr);
    if (!scaler) return nullptr;
    std::vector<uint8_t> rgba(kWidth * kHeight * 4);
    uint8_t* dst[] = {rgba.data(), nullptr, nullptr, nullptr};
    int lines[] = {kWidth * 4, 0, 0, 0};
    const int output = sws_scale(scaler, frame->data, frame->linesize, 0, frame->height, dst, lines);
    sws_freeContext(scaler);
    if (output != kHeight) return nullptr;
    auto bytes = env->NewByteArray(static_cast<jsize>(rgba.size()));
    if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(rgba.size()), reinterpret_cast<jbyte*>(rgba.data()));
    return bytes;
}

// Numeric fields are copied once, at return, so per-packet diagnostics never cross JNI.
enum Stage { Setup, Open, Stream, Codec, Seek, Read, Send, Receive, Timestamp, Scale, Done };
struct Report {
    jlong values[7] = {Setup, 0, 0, 0, -1, 0, 0}; // stage, fferr, bytes, packets, frame us, timeout, byte limit
};
inline jbyteArray decode_frame(JNIEnv* env, jobject source, jlong length, jlong time_us, Report& report) {
    if (!source || length <= 0 || time_us < 0) return nullptr;
    auto cls = env->GetObjectClass(source);
    if (!cls) return nullptr;
    auto method = env->GetMethodID(cls, "readAt", "(J[BII)I");
    if (!method) return nullptr;
    auto bytes = env->NewByteArray(kChunk);
    if (!bytes) return nullptr;
    Reader reader{env, source, bytes, method, length};
    struct Finish {
        Reader& reader;
        Report& report;
        ~Finish() {
            report.values[2] = 8 * 1024 * 1024 - reader.bytes_left;
            report.values[5] = expired(&reader);
            report.values[6] = reader.bytes_left <= 0;
        }
    } finish{reader, report};
    Resources r;
    auto* buffer = static_cast<uint8_t*>(av_malloc(kChunk));
    if (!buffer) return nullptr;
    r.io = avio_alloc_context(buffer, kChunk, 0, &reader, read, nullptr, seek);
    if (!r.io) { av_free(buffer); return nullptr; }
    r.format = avformat_alloc_context();
    if (!r.format) return nullptr;
    r.format->pb = r.io;
    r.format->flags |= AVFMT_FLAG_CUSTOM_IO;
    r.format->interrupt_callback = {expired, &reader};
    r.format->io_open = [](AVFormatContext*, AVIOContext**, const char*, int, AVDictionary**) { return AVERROR(EACCES); };
    AVDictionary* options = nullptr;
    av_dict_set(&options, "format_whitelist", "mov,matroska,webm,mpegts", 0);
    report.values[0] = Open;
    const int opened = avformat_open_input(&r.format, nullptr, nullptr, &options);
    av_dict_free(&options);
    if (opened < 0) { report.values[1] = opened; return nullptr; }
    report.values[0] = Stream;
    const AVCodec* codec = nullptr;
    int index = av_find_best_stream(r.format, AVMEDIA_TYPE_VIDEO, -1, -1, &codec, 0);
    if (index < 0 || !codec) { report.values[1] = index; return nullptr; }
    auto* stream = r.format->streams[index];
    report.values[0] = Codec;
    r.decoder = avcodec_alloc_context3(codec);
    if (!r.decoder || avcodec_parameters_to_context(r.decoder, stream->codecpar) < 0) return nullptr;
    r.decoder->thread_count = 2;
    r.decoder->skip_frame = AVDISCARD_NONREF;
    r.decoder->max_pixels = 4096LL * 2304;
    int status = avcodec_open2(r.decoder, codec, nullptr);
    if (status < 0) { report.values[1] = status; return nullptr; }
    const int64_t start = stream->start_time == AV_NOPTS_VALUE ? 0 : stream->start_time;
    const int64_t delta = av_rescale_q(time_us, AVRational{1,1000000}, stream->time_base);
    if (delta < 0 || start > INT64_MAX - delta) return nullptr;
    const int64_t target = start + delta;
    report.values[0] = Seek;
    if (time_us) {
        status = av_seek_frame(r.format, index, target, AVSEEK_FLAG_BACKWARD);
        if (status < 0) { report.values[1] = status; return nullptr; }
    }
    r.packet = av_packet_alloc();
    r.frame = av_frame_alloc();
    if (!r.packet || !r.frame) return nullptr;
    for (int i = 0; i < 512 && !expired(&reader); ++i) {
        report.values[0] = Read;
        report.values[3]++;
        status = av_read_frame(r.format, r.packet);
        bool eof = status == AVERROR_EOF;
        if (status < 0 && !eof) { report.values[1] = status; return nullptr; }
        bool video = eof || r.packet->stream_index == index;
        report.values[0] = Send;
        int sent = video ? avcodec_send_packet(r.decoder, eof ? nullptr : r.packet) : 0;
        av_packet_unref(r.packet);
        if (!video) continue;
        if (sent < 0) { report.values[1] = sent; return nullptr; }
        report.values[0] = Receive;
        while (!expired(&reader) && (status = avcodec_receive_frame(r.decoder, r.frame)) == 0) {
            const auto pts = r.frame->best_effort_timestamp;
            if (pts != AV_NOPTS_VALUE) {
                const auto frame_us = av_rescale_q(pts - start, stream->time_base, AVRational{1,1000000});
                report.values[4] = frame_us;
                if (frame_us >= time_us - 500000) {
                    if (frame_us > time_us + 1000000) { report.values[0] = Timestamp; return nullptr; }
                    report.values[0] = Scale;
                    auto result = scale(env, r.frame);
                    if (result) report.values[0] = Done;
                    return result;
                }
            }
            av_frame_unref(r.frame);
        }
        if (status < 0 && status != AVERROR(EAGAIN) && status != AVERROR_EOF) {
            report.values[1] = status;
            return nullptr;
        }
        if (eof) { report.values[1] = AVERROR_EOF; break; }
    }
    return nullptr;
}
inline jbyteArray decode(JNIEnv* env, jclass, jobject source, jlong length, jlong time_us) {
    Report report;
    return decode_frame(env, source, length, time_us, report);
}
inline jbyteArray decode_report(JNIEnv* env, jclass, jobject source, jlong length, jlong time_us, jlongArray details) {
    Report report;
    auto pixels = decode_frame(env, source, length, time_us, report);
    if (!env->ExceptionCheck() && details && env->GetArrayLength(details) >= 7)
        env->SetLongArrayRegion(details, 0, 7, report.values);
    return pixels;
}
}  // namespace cached_preview
