import Testing
@testable import TennaNova

struct MediaCenterTests {
    @Test func playingPositionAdvancesFromItsReceiveAnchor() {
        var log = MediaLog()
        log.apply(makeMedia(), at: TestClock.origin)
        #expect(log.current?.position(at: TestClock.after(12)) == 42_000)
    }

    @Test func pausedAndBufferingPositionsStayFixed() {
        var paused = MediaLog()
        paused.apply(makeMedia(state: "paused", speed: 0), at: TestClock.origin)
        #expect(paused.current?.position(at: TestClock.after(20)) == 30_000)

        var buffering = MediaLog()
        buffering.apply(makeMedia(state: "buffering", speed: 1), at: TestClock.origin)
        #expect(buffering.current?.position(at: TestClock.after(20)) == 30_000)
    }

    @Test func positionIsClampedToTheTrackDuration() {
        var log = MediaLog()
        log.apply(makeMedia(positionMs: 175_000), at: TestClock.origin)
        #expect(log.current?.position(at: TestClock.after(20)) == 180_000)
    }

    @Test func aNewSessionReplacesTheOldOneAndDropsItsPendingCommand() {
        var log = MediaLog()
        log.apply(makeMedia(sessionId: "old"))
        log.began(clientId: "command", action: .pause)
        log.apply(makeMedia(sessionId: "new", title: "A New Track"))
        log.apply(MediaCommandResult(clientId: "command", sessionId: "old",
                                     action: "pause", ok: false, error: "too late"))
        #expect(log.current?.sessionId == "new")
        #expect(log.current?.failure == nil)
    }

    @Test func onlyTheMatchingCommandResultCanShowAFailure() {
        var log = MediaLog()
        log.apply(makeMedia())
        log.began(clientId: "expected", action: .next)
        log.apply(MediaCommandResult(clientId: "other", sessionId: "session-1",
                                     action: "next", ok: false, error: "wrong"))
        #expect(log.current?.failure == nil)
        log.apply(MediaCommandResult(clientId: "expected", sessionId: "session-1",
                                     action: "next", ok: false, error: "No next item."))
        #expect(log.current?.failure == "No next item.")
    }

    @Test func clearingRemovesLivePlaybackAndCommands() {
        var log = MediaLog()
        log.apply(makeMedia())
        log.began(clientId: "pending", action: .pause)
        log.clear()
        #expect(log.current == nil)
        log.apply(MediaCommandResult(clientId: "pending", sessionId: "session-1",
                                     action: "pause", ok: false, error: "stale"))
        #expect(log.current == nil)
    }
}
