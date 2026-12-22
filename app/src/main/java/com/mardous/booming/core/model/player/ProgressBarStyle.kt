package com.mardous.booming.core.model.player

/**
 * Style of the seek/progress bar shown on the player screen.
 */
enum class ProgressBarStyle {
    /** Original slider, sized by the player layout (thick on expressive style). */
    Default,

    /** Thin Material 3 Expressive flat linear progress style, still seekable. */
    Flat,

    /** Wavy squiggly seek bar. */
    Squiggly
}
