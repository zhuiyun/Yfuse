package tests.provider

import std.unittest.*
import std.unittest.testmacro.*
import com.yfuse.harmony.entry.data.*
import com.yfuse.harmony.entry.provider.*
import com.yfuse.harmony.entry.storage.*

private class PlaybackDocuments <: StringPreferenceStore {
    public var content = ""
    public func read(key: String): ApiResult<String> {
        if (key != "playback_progress_v1") { throw Exception("Unexpected preference key") }
        return ApiResult<String>.Success(content)
    }
    public func writeAndFlush(key: String, value: String): ApiResult<Unit> {
        if (key != "playback_progress_v1") { throw Exception("Unexpected preference key") }
        content = value
        return ApiResult<Unit>.Success(())
    }
}

private func requireSuccess<T>(result: ApiResult<T>): T {
    return match (result) {
        case Success(value) => value
        case Failure(problem) => throw Exception(problem.message)
    }
}

@Test
func stale_tab_receipt_cannot_replace_a_new_seek_or_another_servers_record(): Unit {
    let documents = PlaybackDocuments()
    let first = PlaybackProgressStore(documents)
    let other = PlaybackProgressStore(documents)
    let sent = PlaybackCheckpoint(55000, 200, true)
    let seek = PlaybackCheckpoint(10000, 300, true)
    requireSuccess(first.save("one", "episode", sent))
    requireSuccess(other.save("one", "episode", seek))
    requireSuccess(other.save("two", "episode", PlaybackCheckpoint(17000, 400, true)))
    requireSuccess(first.save("one", "episode", sent, confirmed: true))
    let restored = PlaybackProgressStore(documents)
    requireSuccess(restored.restore())
    @Expect(restored.position("one", "episode", 5000, 0), 10000)
    @Expect(restored.position("two", "episode", 5000, 0), 17000)
    requireSuccess(other.save("one", "episode", seek, confirmed: true))
    requireSuccess(restored.restore())
    @Expect(restored.position("one", "episode", 5000, 0), 5000)
    @Expect(restored.position("one", "episode", 5000, 250), 10000)
    @Expect(restored.position("one", "episode", 5000, 350), 5000)
}

@Test
func emby_detail_requires_a_position_before_trusting_the_play_time(): Unit {
    let server = SavedServer("one", ProviderKind.Emby, "https://example.invalid", "test", "user", "name", "ref")
    let codec = EmbyCompatibleCodec()
    let payload = "{\"Id\":\"episode\",\"UserData\":{\"PlaybackPositionTicks\":50000000,\"LastPlayedDate\":\"1970-01-01T00:00:01.1234567Z\"}}"
    let detail = requireSuccess(codec.decodeDetail(server, payload))
    @Expect(detail.resumePositionMs, 5000)
    @Expect(detail.resumeUpdatedAtMs, 1123)
    let missing = requireSuccess(codec.decodeDetail(server, "{\"UserData\":{\"LastPlayedDate\":\"1970-01-01T00:00:01Z\"}}"))
    @Expect(missing.resumeUpdatedAtMs, 0)
}

@Test
func malformed_documents_are_never_overwritten_by_a_late_receipt(): Unit {
    let documents = PlaybackDocuments()
    let store = PlaybackProgressStore(documents)
    let sent = PlaybackCheckpoint(65000, 500, true)
    requireSuccess(store.save("one", "episode", sent))
    documents.content = "damaged"
    let rejected = match (store.save("one", "episode", sent, confirmed: true)) {
        case Failure(_) => true
        case Success(_) => false
    }
    @Expect(rejected, true)
    @Expect(documents.content, "damaged")
}
