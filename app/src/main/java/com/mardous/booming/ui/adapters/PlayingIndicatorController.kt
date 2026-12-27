package com.mardous.booming.ui.adapters

// State helper for the queue screen's playing indicator.
// Color resolution is deliberately NOT shared here: each
// place (Songs/Search/Files/Queue/Mini/Home) keeps its own
// copy with the mode passed in, so one place cannot break
// another and a precompute cannot cache blue under a
// theme-mode key after a mode switch.
// The song lists use the self-contained logic in SongAdapter
// (build #57); the shared RecyclerView controller that briefly
// replaced it broke the Songs list indicator and was removed.

import androidx.media3.common.Player

enum class PlayingIndicatorState {
    NONE, PLAYING, PAUSED, BUFFERING
}

fun playingIndicatorState(
    playbackState: Int,
    isPlaying: Boolean,
    playWhenReady: Boolean
): PlayingIndicatorState = when {
    // Actually rendering audio wins over a stale playbackState:
    // playbackStateFlow starts at STATE_IDLE and is only synced
    // on controller connect / play-state events, so checking
    // IDLE first hid the indicator entirely (no color, no EQ)
    // even while the mini player showed the song playing.
    isPlaying -> PlayingIndicatorState.PLAYING
    // Ended: the song is no longer active, so the row must not
    // keep looking paused forever. IDLE with a current song is
    // treated as paused below instead of hiding the indicator:
    // a cleared queue already yields no current song (NONE at
    // the call site), and IDLE is also the flow's initial value
    // before the first controller sync.
    playbackState == Player.STATE_ENDED -> PlayingIndicatorState.NONE
    // Intent to play but no audio yet: buffering. Queue EQ
    // settles to all-small bars (like pause) and grows back
    // smoothly when audio actually starts, instead of
    // animating/freezing through the song-change transition.
    playWhenReady -> PlayingIndicatorState.BUFFERING
    else -> PlayingIndicatorState.PAUSED
}
