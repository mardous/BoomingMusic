package com.mardous.booming.core.model

enum class MediaEvent {
    MediaContentChanged,

    // Cover art was edited in place (tag editor). Separate from
    // MediaContentChanged, which also fires for unrelated
    // MediaStore changes: only this one should force the
    // player/mini cover (and its colors) to reload.
    CoverArtChanged,
    FavoriteContentChanged,
    PlaybackRestored,
    PlaybackStarted
}