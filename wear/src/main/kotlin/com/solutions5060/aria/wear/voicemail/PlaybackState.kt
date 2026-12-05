package com.solutions5060.aria.wear.voicemail

enum class PlaybackState { IDLE, LOADING, PLAYING, PAUSED, FAILED }

enum class PlaybackEvent { TAP, STARTED, FINISHED, ERROR }

/** What the Play button does next; pure so the rules are pinned by a test. */
object Playback {
    fun next(state: PlaybackState, event: PlaybackEvent): PlaybackState = when (event) {
        PlaybackEvent.TAP -> when (state) {
            PlaybackState.IDLE, PlaybackState.FAILED -> PlaybackState.LOADING
            PlaybackState.PLAYING -> PlaybackState.PAUSED
            PlaybackState.PAUSED -> PlaybackState.PLAYING
            PlaybackState.LOADING -> PlaybackState.LOADING
        }
        PlaybackEvent.STARTED -> if (state == PlaybackState.LOADING) PlaybackState.PLAYING else state
        PlaybackEvent.FINISHED -> PlaybackState.IDLE
        PlaybackEvent.ERROR -> PlaybackState.FAILED
    }
}
