package com.solutions5060.aria.wear.voicemail

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTest {
    private fun run(start: PlaybackState, vararg events: PlaybackEvent) =
        events.fold(start) { s, e -> Playback.next(s, e) }

    @Test fun tapLoadsThenStartsPlaying() =
        assertEquals(PlaybackState.PLAYING, run(PlaybackState.IDLE, PlaybackEvent.TAP, PlaybackEvent.STARTED))

    @Test fun tapWhileLoadingChangesNothing() =
        assertEquals(PlaybackState.LOADING, run(PlaybackState.IDLE, PlaybackEvent.TAP, PlaybackEvent.TAP))

    @Test fun errorIsNotFinished() {
        assertEquals(PlaybackState.FAILED, run(PlaybackState.PLAYING, PlaybackEvent.ERROR))
        assertEquals(PlaybackState.IDLE, run(PlaybackState.PLAYING, PlaybackEvent.FINISHED))
    }

    @Test fun nextPlayClearsTheFailure() =
        assertEquals(PlaybackState.LOADING, run(PlaybackState.FAILED, PlaybackEvent.TAP))

    @Test fun pauseAndResume() {
        assertEquals(PlaybackState.PAUSED, run(PlaybackState.PLAYING, PlaybackEvent.TAP))
        assertEquals(PlaybackState.PLAYING, run(PlaybackState.PAUSED, PlaybackEvent.TAP))
    }
}
