package com.mardous.booming.ui.screen.player

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.model.action.QueueClearingBehavior
import com.mardous.booming.core.model.action.SongClickBehavior
import com.mardous.booming.core.model.player.MetadataField
import com.mardous.booming.core.model.player.PlayerColorScheme
import com.mardous.booming.core.model.player.PlayerColorSchemeMode
import com.mardous.booming.core.model.shuffle.GroupShuffleMode
import com.mardous.booming.core.model.shuffle.OpenShuffleMode
import com.mardous.booming.core.model.shuffle.ShuffleOperationState
import com.mardous.booming.core.model.shuffle.SpecialShuffleMode
import com.mardous.booming.core.sort.SongSortMode
import com.mardous.booming.data.SongProvider
import com.mardous.booming.data.local.room.PlaylistEntity
import com.mardous.booming.data.mapper.toSongs
import com.mardous.booming.data.model.Song
import com.mardous.booming.data.repository.Repository
import com.mardous.booming.extensions.isNightMode
import com.mardous.booming.extensions.resources.primaryColor
import com.mardous.booming.extensions.resources.surfaceColor
import com.mardous.booming.extensions.systemContrast
import com.mardous.booming.playback.Playback
import com.mardous.booming.playback.ProgressObserver
import com.mardous.booming.playback.QueueStateHolder
import com.mardous.booming.playback.shuffle.ShuffleManager
import com.mardous.booming.util.NOW_PLAYING_EXTRA_INFO
import com.mardous.booming.util.PLAYER_BLUR_RADIUS
import com.mardous.booming.util.Preferences
import com.mardous.booming.util.REMEMBER_SHUFFLE_MODE
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private fun List<Song>.toMediaItems() = mapNotNull { songs ->
    songs.toMediaItem().takeUnless { item -> item == MediaItem.EMPTY }
}

@OptIn(FlowPreview::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerViewModel(
    private val preferences: SharedPreferences,
    private val repository: Repository,
    queueStateHolder: QueueStateHolder
) : ViewModel(), Player.Listener {

    private val progressObserver = ProgressObserver(intervalMs = 100)
    private val shuffleManager = ShuffleManager()
    private var mediaController: MediaController? = null

    // Player instance from the most recent listener callback
    // (onEvents / onRepeatModeChanged). onMediaItemTransition
    // carries no player, and mediaController can be null or the
    // previous released instance around a reconnect, so repeat
    // decisions read repeat mode / timeline from the callback
    // player that actually transitioned. Cleared when the
    // controller disconnects or is replaced.
    private var callbackPlayer: Player? = null
    private var callbackRepeatMode: Int? = null

    val queueFlow = queueStateHolder.queue
    val queue get() = queueFlow.value
    /** Queue + position as one atomic value (no stale-index window). */
    val queueStateFlow = queueStateHolder.state
    val positionFlow = queueStateHolder.position
    val position get() = positionFlow.value
    val shuffleModeFlow = queueStateHolder.shuffleMode
    val shuffleModeEnabled get() = shuffleModeFlow.value
    val repeatModeFlow = queueStateHolder.repeatMode
    val repeatMode get() = repeatModeFlow.value

    val currentSongFlow = queueStateHolder.currentSong.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = Song.emptySong
    )
    val currentSong get() = currentSongFlow.value

    val nextSongFlow = queueStateHolder.nextSong.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = Song.emptySong
    )
    val nextSong get() = nextSongFlow.value

    private val _isPlayingFlow = MutableStateFlow(false)
    val isPlayingFlow = _isPlayingFlow.asStateFlow()
    val isPlaying get() = _isPlayingFlow.value

    // Intent to play, separate from actually rendering audio: while
    // buffering playWhenReady is true but isPlaying is false, and
    // the play/pause button must pause (not call play() again).
    private val _playWhenReadyFlow = MutableStateFlow(false)
    val playWhenReadyFlow = _playWhenReadyFlow.asStateFlow()
    val playWhenReady get() = _playWhenReadyFlow.value

    // Raw playback state so list indicators can tell buffering
    // (playWhenReady, not yet playing) and ended (no longer the
    // active song) apart from a plain pause.
    private val _playbackStateFlow = MutableStateFlow(Player.STATE_IDLE)
    val playbackStateFlow = _playbackStateFlow.asStateFlow()
    val playbackState get() = _playbackStateFlow.value

    private val _progressFlow = MutableStateFlow(C.TIME_UNSET)
    val progressFlow = _progressFlow.asStateFlow()
    val progress get() = progressFlow.value

    private val _durationFlow = MutableStateFlow(C.TIME_UNSET)
    val durationFlow = _durationFlow.asStateFlow()
    val duration get() = durationFlow.value

    private val _playbackSpeed = MutableStateFlow(1f)
    val playbackSpeed = _playbackSpeed.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val extraInfoFlow = currentSongFlow
        .debounce(500.milliseconds)
        .distinctUntilChangedBy { it.id }
        .mapLatest { song ->
            withContext(IO) {
                getExtraInfo(song)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    private val _colorScheme = MutableStateFlow(PlayerColorScheme.Unspecified)
    val colorSchemeFlow = _colorScheme.asStateFlow()
    val colorScheme get() = colorSchemeFlow.value
    // Latest scheme request wins: rapid next/previous launches overlapping
    // generations on Dispatchers.Default, and a slower older generation
    // must not publish over a newer song's scheme (it would also trigger
    // a backwards reveal via its songId tag). The generation counter is
    // the real guard, since scheme generation is CPU work that does not
    // observe coroutine cancellation; cancelling the previous job just
    // avoids starting work that is already stale.
    private val schemeGeneration = AtomicLong(0L)
    private var schemeJob: Job? = null
    // Guards every _colorScheme publish together with the reveal nonce
    // counter. Scheme generation publishes from Dispatchers.Default
    // while a repeat-one restart bumps the nonce from the player
    // listener (main thread): without atomicity, a generation that
    // read the nonce just before the bump would publish over the
    // bumped scheme with the old nonce and the repeat reveal would
    // be lost, and a bump that read the scheme just before a
    // generation published would overwrite the new scheme with the
    // old colors. The counter lives outside the scheme so a repeat
    // that lands while a generation is still in flight (or while the
    // current scheme is not enhanced) is still carried into the
    // scheme that generation publishes.
    private val schemeLock = Any()
    private var revealNonceCounter: Long = 0L
    // Latest scheme generation still in flight, if any: its mode and
    // the queue entry it is being generated for. A repeat restart
    // while a scheme is generating must not publish its nonce bump
    // on the current scheme when that scheme belongs to a different
    // entry (the bump would reveal the old song's colors, then the
    // new song's scheme would reveal again), nor on a non-enhanced
    // scheme when an enhanced one for the same entry is on its way
    // (the player would record the nonce and the enhanced scheme
    // would no longer look like a restart). Leaving the bump
    // unpublished lets the pending scheme carry it instead, so the
    // restart still reveals exactly once. Guarded by schemeLock.
    private var pendingSchemeMode: PlayerColorSchemeMode? = null
    private var pendingSchemeSongId: Long = -1L
    private var pendingSchemeQueueIndex: Int = -1
    // Identity of the latest scheme request, for dedupe: every queue
    // emission re-requests the current song's scheme, and regenerating
    // (Material You generation especially) for an identical request
    // is wasted work that also re-emits an equal scheme. The key
    // covers everything generation reads: mode, entry tags, palette,
    // night mode, Material You theme, system contrast, blur radius.
    private var lastSchemeRequestKey: SchemeRequestKey? = null
    // Whether the latest request actually published its scheme.
    // Dedupe may only skip/retag when it did: after a failed
    // generation the published scheme still holds older colors,
    // and an identical re-request must retry instead of being
    // deduped away. Guarded by schemeLock.
    private var lastSchemeRequestPublished: Boolean = false

    private data class SchemeRequestKey(
        val mode: PlayerColorSchemeMode,
        val songId: Long,
        val songDataPath: String,
        val songVolumeName: String?,
        val queueIndex: Int,
        val backgroundColor: Int,
        val primaryColor: Int,
        val primaryTextColor: Int,
        val secondaryTextColor: Int,
        val isNightMode: Boolean,
        val isMaterialYouTheme: Boolean,
        // Dark -> Black keeps night mode on, and wallpaper dynamic
        // colors change without any toggle: without the theme name
        // and resolved theme colors in the key, dedupe kept serving
        // the old (dark gray) AppTheme/SimpleColor surface.
        val generalTheme: String,
        val themeSurfaceColor: Int,
        val themePrimaryColor: Int,
        val systemContrast: Float,
        val blurRadius: Int
    )

    /** Current reveal nonce, including bumps not yet published on a scheme. */
    val revealNonce: Long
        get() = synchronized(schemeLock) { revealNonceCounter }

    // Genuine song transitions (next/previous, auto-advance, repeat-one)
    // counted so the player can tell them apart from playlist edits.
    // Reordering, adding or removing queue items shifts the current
    // song's timeline index without changing the song; a scheme that
    // only differs by that shifted index must not run the enhanced
    // reveal, while next/previous between duplicate entries of the
    // same song (also an index-only difference) must. So a playlist
    // change records the index it left the current song at and the
    // transition count at that moment: the player suppresses the
    // reveal only when no genuine transition has happened since the
    // last applied scheme. Listener callbacks and scheme application
    // both run on the main thread, so plain vars are safe here.
    var genuineTransitionCount: Long = 0L
        private set
    var playlistChangeIndex: Int = -1
        private set
    var playlistChangeTransitionCount: Long = -1L
        private set

    // Manual positioning seeks (progress-bar scrub, lyrics tap,
    // seek-back landing at the start) reach the player as the same
    // SEEK discontinuity as a previous-button restart, so the
    // discontinuity alone cannot tell them apart. The seek entry
    // points below record a short-lived marker before issuing a
    // manual seek to the start; onPositionDiscontinuity consumes
    // it and does not count that seek as a restart. Previous/next
    // taps clear the marker first, so they still reveal even right
    // after a scrub. Main-thread only, like the counters above.
    private var manualSeekRestartSuppressUntilMs: Long = 0L
    private var manualSeekRestartMediaItemIndex: Int = -1
    // Second, reveal-decision token for the same manual seek. The
    // discontinuity marker above only stops the nonce bump when the
    // seek arrives exactly as a same-index SEEK discontinuity; on
    // device the reveal still fired, so some other callback order
    // (transition clearing the marker, scheme re-emission carrying
    // a bumped nonce or shifted index) reached the player. The
    // player therefore also asks here, at the moment it would
    // reveal, whether this same-song scheme follows a manual
    // seek to the start. Previous/next taps clear both tokens
    // before issuing, so they still reveal immediately after a
    // scrub, and onMediaItemTransition keeps this token only
    // for a SEEK transition: AUTO, REPEAT and PLAYLIST_CHANGED
    // are genuine transitions and clear it before counting /
    // bumping, so they can never be suppressed by a stale
    // token. Keyed to the nonce at seek time: only the scheme
    // carrying that seek's own bump (or an index-only re-tag with
    // the same nonce) is suppressed, never a later repeat.
    private var manualSeekRevealSuppressUntilMs: Long = 0L
    private var manualSeekRevealSongId: Long = -1L
    private var manualSeekRevealNonceAtSeek: Long = -1L

    // Latest open-queue request wins: rapid album taps launched
    // overlapping IO conversions and whichever finished last (not
    // the last tapped) replaced the queue. A request made before
    // the controller connected is kept and replayed on connect
    // instead of being silently dropped.
    private data class PendingOpenQueue(
        val queue: List<Song>,
        val position: Int,
        val startPlaying: Boolean,
        val shuffleMode: OpenShuffleMode,
        // Shuffle-play (openAndShuffleQueue) resets to the first
        // shuffled entry instead of opening at [position], so it
        // cannot be replayed as a plain openQueue at position 0:
        // that would always start on the first listed song. The
        // flag keeps one pending slot (latest request wins, plain
        // or shuffled) while preserving each request's semantics.
        val shufflePlay: Boolean = false
    )
    private var pendingOpenQueue: PendingOpenQueue? = null
    private var openQueueJob: Job? = null
    private val openQueueGeneration = AtomicLong(0L)

    private val _shuffleOperationState = MutableStateFlow(ShuffleOperationState())
    val shuffleOperationState = _shuffleOperationState.asStateFlow()

    private val _stopAfterPosition = Channel<Pair<String?, Boolean>>(Channel.BUFFERED)
    val stopAfterPosition = _stopAfterPosition.receiveAsFlow()

    init {
        viewModelScope.launch {
            queueFlow.collect { queue ->
                if (queue.isEmpty()) {
                    // Last song removed / queue cleared: drop the old
                    // scheme, progress and play state instead of
                    // leaving the removed song's colors and position
                    // up as a ghost until the next queue arrives.
                    synchronized(schemeLock) {
                        schemeGeneration.incrementAndGet()
                        schemeJob?.cancel()
                        schemeJob = null
                        pendingSchemeMode = null
                        lastSchemeRequestKey = null
                        lastSchemeRequestPublished = false
                        _colorScheme.value = PlayerColorScheme.Unspecified
                    }
                    _progressFlow.value = C.TIME_UNSET
                    _durationFlow.value = C.TIME_UNSET
                    _playWhenReadyFlow.value = false
                    _playbackStateFlow.value = Player.STATE_IDLE
                    setIsPlaying(false)
                }
            }
        }
    }

    override fun onCleared() {
        callbackPlayer = null
        callbackRepeatMode = null
        progressObserver.stop()
        schemeJob?.cancel()
        schemeJob = null
    }

    fun setMediaController(mediaController: MediaController?) {
        if (this.mediaController == mediaController) return
        // A replaced/disconnected controller invalidates the
        // callback player captured from the old instance.
        callbackPlayer = null
        callbackRepeatMode = null
        this.mediaController = mediaController
        if (mediaController != null) {
            // Always re-sync from the new controller: keeping the old
            // controller's progress/duration/play state across a
            // reconnect showed a stale position until the next event.
            _playWhenReadyFlow.value = mediaController.playWhenReady
            _playbackStateFlow.value = mediaController.playbackState
            setIsPlaying(mediaController.isPlaying)
            _progressFlow.value = mediaController.contentPosition
            _durationFlow.value = mediaController.contentDuration
            // A queue tapped before the controller connected was
            // silently dropped; replay the latest such request.
            pendingOpenQueue?.let { pending ->
                pendingOpenQueue = null
                if (pending.shufflePlay) {
                    openAndShuffleQueue(pending.queue)
                } else {
                    openQueue(
                        pending.queue, pending.position,
                        pending.startPlaying, pending.shuffleMode
                    )
                }
            }
        } else {
            _playWhenReadyFlow.value = false
            _playbackStateFlow.value = Player.STATE_IDLE
            setIsPlaying(false)
        }
    }

    private fun setIsPlaying(isPlaying: Boolean) {
        _isPlayingFlow.value = isPlaying
        if (isPlaying) {
            progressObserver.start {
                mediaController?.let { controller ->
                    _progressFlow.value = controller.contentPosition
                    _durationFlow.value = controller.contentDuration
                }
            }
        } else {
            progressObserver.stop()
        }
    }

    fun getExtraInfo(song: Song): String? {
        return if (Preferences.displayExtraInfo) {
            MetadataField.getMetadataValue(
                song = song,
                fields = Preferences.getExtraInfoContent(
                    key = NOW_PLAYING_EXTRA_INFO,
                    defaultContent = Preferences.getDefaultNowPlayingInfo()
                )
            )
        } else null
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        // The callback carries the authoritative new mode even
        // when mediaController is null/stale; remember it for
        // the next repeat transition decision.
        callbackRepeatMode = repeatMode
    }

    override fun onEvents(player: Player, events: Player.Events) {
        callbackPlayer = player
        if (events.contains(Player.EVENT_REPEAT_MODE_CHANGED)) {
            callbackRepeatMode = player.repeatMode
        }
        val isPlayStateEvent = events.containsAny(
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAY_WHEN_READY_CHANGED
        )
        if (isPlayStateEvent) {
            _playWhenReadyFlow.value = player.playWhenReady
            _playbackStateFlow.value = player.playbackState
            setIsPlaying(player.playWhenReady && player.isPlaying)
            if (player.playbackState == Player.STATE_READY) {
                _progressFlow.value = player.contentPosition
                _durationFlow.value = player.contentDuration
            }
        }
        if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
            _progressFlow.value = player.contentPosition
            _durationFlow.value = player.contentDuration
        }
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
            // Queue edit (reorder/add/remove/replace): the current
            // song may have shifted to a different timeline index
            // without changing. Remember where it landed so the
            // player does not mistake the shifted index for a move
            // to a duplicate entry. Read the index from the callback
            // player, not mediaController: the controller reference
            // can still be the previous (released) instance or null
            // around a reconnect, while the callback player is the
            // one that actually changed. onEvents runs after the
            // specific transition callback for the same change, so a
            // genuine transition in this batch has already been
            // counted and playlistChangeTransitionCount records the
            // count including it; the shift guard also requires an
            // unchanged reveal nonce, which a genuine playlist
            // transition bumps, so a replaced queue is never
            // mistaken for a mere shift.
            playlistChangeIndex = player.currentMediaItemIndex
            playlistChangeTransitionCount = genuineTransitionCount
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // A transition supersedes the discontinuity marker. The
        // reveal-decision token is kept only for a SEEK
        // transition: a manual seek can surface as one (same
        // song, shifted index) and clearing the token there was
        // one way the scrub-to-start reveal survived. AUTO,
        // REPEAT and PLAYLIST_CHANGED are genuine transitions,
        // not manual positioning, so they clear the token below
        // before counting / bumping and always reveal.
        manualSeekRestartSuppressUntilMs = 0L
        manualSeekRestartMediaItemIndex = -1
        when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> {
                clearManualSeekRevealSuppression()
                genuineTransitionCount++
                playlistChangeIndex = -1
            }

            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> {
                genuineTransitionCount++
                playlistChangeIndex = -1
            }

            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> {
                clearManualSeekRevealSuppression()
                genuineTransitionCount++
                // REPEAT covers two different moves: repeat-one
                // (or repeat-all on a one-song queue) restarts the
                // same entry, while repeat-all on a longer queue
                // wraps from the last entry to a different one.
                // Only the same-entry restart needs the reveal
                // nonce: no new scheme is generated for it, so the
                // bump is what re-runs the circular reveal. A wrap
                // is a normal song change like auto-advance: the
                // scheme generated for the wrapped-to entry reveals
                // via its song/index change, and publishing a nonce
                // bump on the current scheme would reveal the
                // previous song's colors first, then reveal again
                // when the new scheme arrives.
                // Read mode/timeline from the callback player,
                // not mediaController: around a reconnect the
                // controller reference can be null or the
                // previous released instance, which lost or
                // misjudged the repeat reveal. The repeat-mode
                // callback value wins when present.
                val controller = callbackPlayer ?: mediaController
                val activeRepeatMode = callbackRepeatMode
                    ?: controller?.repeatMode
                val isSameEntryRestart = when {
                    controller == null -> null
                    activeRepeatMode == Player.REPEAT_MODE_ONE -> true
                    activeRepeatMode == Player.REPEAT_MODE_ALL &&
                        controller.mediaItemCount == 1 -> true
                    activeRepeatMode == Player.REPEAT_MODE_ALL &&
                        controller.mediaItemCount > 1 -> false
                    // Repeat off (or an empty timeline) should not
                    // produce a REPEAT transition; the controller
                    // state may be stale around a reconnect.
                    else -> null
                }
                when (isSameEntryRestart) {
                    true -> {
                        // A same-entry repeat does not move the
                        // current song, so a playlist shift recorded
                        // just before it must stay recognizable: keep
                        // playlistChangeIndex and refresh its
                        // transition count to include this repeat.
                        // Clearing it made the shifted-index scheme
                        // arriving after the repeat look like a second
                        // song change and reveal twice.
                        playlistChangeTransitionCount = genuineTransitionCount
                        // Publish the bump on the current scheme only
                        // when that scheme is tagged for the restarted
                        // entry. A stale scheme (previous song still
                        // published, restarted entry's scheme pending,
                        // or the entry shifted by a queue edit) must
                        // not reveal its colors: leave the bump
                        // unpublished and the scheme generated or
                        // retagged for the restarted entry carries it,
                        // revealing exactly once. bumpRevealNonce's
                        // pending/playlist guards still apply on top.
                        val scheme = colorScheme
                        val restartedSongId =
                            mediaItem?.mediaId?.toLongOrNull()
                        val schemeIsForRestartedEntry =
                            scheme != PlayerColorScheme.Unspecified &&
                                controller != null &&
                                scheme.queueIndex ==
                                controller.currentMediaItemIndex &&
                                (restartedSongId == null ||
                                    scheme.songId == restartedSongId)
                        bumpRevealNonce(
                            publishOnCurrentScheme =
                            schemeIsForRestartedEntry
                        )
                    }

                    false -> {
                        // Wrap to a different entry: mirror
                        // auto-advance (AUTO above). No nonce bump,
                        // and a playlist shift recorded for the
                        // previous entry no longer describes the
                        // current song.
                        playlistChangeIndex = -1
                    }

                    null -> {
                        // Cannot prove same-entry or wrap (no
                        // controller, or repeat off): never publish
                        // on a scheme that may be the previous
                        // song's, but still bump unpublished so
                        // either move reveals exactly once on the
                        // next scheme for the current entry instead
                        // of losing a repeat-one reveal. Keeping the
                        // playlist shift recognizable is safe here:
                        // the bumped nonce alone defeats the
                        // player's playlist-shift suppression.
                        playlistChangeTransitionCount = genuineTransitionCount
                        bumpRevealNonce(publishOnCurrentScheme = false)
                    }
                }
            }

            Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> {
                // A new queue (or the current item removed/replaced)
                // is a genuine transition even when the same song
                // lands at the same index: without counting it, the
                // shift guard could suppress the reveal and the
                // background-suppression logic could treat the new
                // queue's scheme as a catch-up. Bump the nonce but
                // leave it unpublished: the current scheme still
                // holds the old queue's colors, and the scheme
                // generated for the new queue carries the bump, so
                // it reveals exactly once.
                clearManualSeekRevealSuppression()
                genuineTransitionCount++
                playlistChangeIndex = -1
                bumpRevealNonce(publishOnCurrentScheme = false)
            }
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        // Previous-restart: seekToPrevious past the restart
        // threshold restarts the same entry without a media item
        // transition, so nothing else would run the reveal. Treat
        // it like a repeat restart. A manual scrub/seek-back to
        // the start arrives identically, but seekTo/seekBack armed
        // the marker above: that is positioning within the same
        // song, not a song change, so it must not reveal. A seek
        // within the first seconds, or to a different entry (that
        // arrives as a SEEK transition), does not count either.
        if (reason == Player.DISCONTINUITY_REASON_SEEK &&
            oldPosition.mediaItemIndex == newPosition.mediaItemIndex &&
            oldPosition.positionMs > RESTART_SEEK_FROM_MS &&
            newPosition.positionMs < RESTART_SEEK_TO_MS
        ) {
            val isManualSeekToStart =
                SystemClock.uptimeMillis() < manualSeekRestartSuppressUntilMs &&
                    (manualSeekRestartMediaItemIndex == -1 ||
                        newPosition.mediaItemIndex ==
                        manualSeekRestartMediaItemIndex)
            manualSeekRestartSuppressUntilMs = 0L
            manualSeekRestartMediaItemIndex = -1
            if (!isManualSeekToStart) {
                genuineTransitionCount++
                playlistChangeTransitionCount = genuineTransitionCount
                bumpRevealNonce(publishOnCurrentScheme = true)
            }
        }
    }

    /**
     * Bumps the reveal nonce for a same-entry restart (repeat,
     * previous-restart) or a queue replacement.
     *
     * With [publishOnCurrentScheme], the bump is published on the
     * current scheme so the player reveals (enhanced) or just
     * records the nonce (non-enhanced, so a later switch to an
     * enhanced mode does not mistake it for a song change) —
     * unless a scheme generation is still in flight that must
     * carry the bump instead (see pendingSchemeMode). Without it,
     * the bump stays unpublished for the next generated scheme.
     */
    private fun bumpRevealNonce(publishOnCurrentScheme: Boolean) {
        synchronized(schemeLock) {
            val nonce = ++revealNonceCounter
            if (!publishOnCurrentScheme) return
            val scheme = colorScheme
            if (scheme == PlayerColorScheme.Unspecified) return
            // A queue edit shifted the current song and its
            // retagged scheme has not arrived yet: publishing the
            // bump on the old-index scheme reveals once, then the
            // shifted scheme (same nonce, new index) reveals again.
            // Leave the bump unpublished; the shifted scheme
            // carries it and reveals exactly once.
            if (playlistChangeIndex != -1 &&
                scheme.queueIndex != -1 &&
                scheme.queueIndex != playlistChangeIndex
            ) {
                return
            }
            val pendingMode = pendingSchemeMode
            val pendingTargetsCurrentEntry = pendingMode != null &&
                pendingSchemeSongId == scheme.songId &&
                pendingSchemeQueueIndex == scheme.queueIndex
            val shouldPublish = when {
                pendingMode == null -> true
                // Pending scheme is for a different entry: publishing
                // now would reveal the old entry's colors and the
                // pending scheme would reveal again.
                !pendingTargetsCurrentEntry -> false
                // Same entry: publish unless an enhanced scheme is
                // on its way over a non-enhanced current one, which
                // must carry the bump to reveal at all.
                else -> scheme.mode.isEnhanced || !pendingMode.isEnhanced
            }
            if (shouldPublish) {
                _colorScheme.value = scheme.copy(revealNonce = nonce)
            }
        }
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        _playbackSpeed.value = playbackParameters.speed
    }

    fun toggleFavorite() {
        mediaController?.sendCustomCommand(SessionCommand(Playback.TOGGLE_FAVORITE, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun cycleRepeatMode() {
        mediaController?.sendCustomCommand(SessionCommand(Playback.CYCLE_REPEAT, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun toggleShuffleMode() {
        mediaController?.sendCustomCommand(SessionCommand(Playback.TOGGLE_SHUFFLE, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        when {
            // Ended: play() alone does not restart; seek back to the
            // start of the current entry first.
            controller.playbackState == Player.STATE_ENDED -> {
                if (controller.mediaItemCount > 0) {
                    controller.seekToDefaultPosition(
                        controller.currentMediaItemIndex.coerceAtLeast(0)
                    )
                }
                controller.play()
            }
            controller.playbackState == Player.STATE_IDLE &&
                controller.mediaItemCount > 0 -> {
                controller.prepare()
                controller.play()
            }
            // Buffering included: playWhenReady is the intent, so a
            // tap pauses instead of calling play() again.
            controller.playWhenReady -> controller.pause()
            else -> controller.play()
        }
    }

    fun play() {
        mediaController?.play()
    }

    fun seekToNext() {
        clearManualSeekRestartSuppression()
        mediaController?.seekToNext()
    }

    fun seekToPrevious() {
        // Previous is a song-change/restart action and must reveal,
        // even immediately after a scrub to the start.
        clearManualSeekRestartSuppression()
        mediaController?.seekToPrevious()
    }

    fun seekForward() {
        clearManualSeekRestartSuppression()
        mediaController?.seekForward()
    }

    fun seekBack() {
        mediaController?.let { controller ->
            val targetMs =
                (controller.contentPosition - controller.seekBackIncrement)
                    .coerceAtLeast(0L)
            armManualSeekRestartSuppression(controller, targetMs)
            controller.seekBack()
        }
    }

    fun seekTo(positionMillis: Long) {
        mediaController?.let { controller ->
            armManualSeekRestartSuppression(
                controller,
                positionMillis.coerceAtLeast(0L)
            )
            controller.seekTo(positionMillis)
        }
    }

    private fun armManualSeekRestartSuppression(
        controller: MediaController,
        targetMs: Long
    ) {
        // Arm for every manual seek landing at the start, whatever
        // the position it started from: requiring the pre-seek
        // position to already be past the restart threshold left
        // the reveal unguarded whenever the controller position
        // was stale or the scrub began inside the threshold.
        if (targetMs < RESTART_SEEK_TO_MS) {
            val untilMs =
                SystemClock.uptimeMillis() + MANUAL_SEEK_SUPPRESS_MS
            manualSeekRestartSuppressUntilMs = untilMs
            manualSeekRestartMediaItemIndex = controller.currentMediaItemIndex
            manualSeekRevealSuppressUntilMs = untilMs
            manualSeekRevealSongId =
                queue.getOrNull(position.current)?.id ?: currentSong.id
            manualSeekRevealNonceAtSeek = revealNonce
        } else {
            clearManualSeekRestartSuppression()
        }
    }

    private fun clearManualSeekRestartSuppression() {
        manualSeekRestartSuppressUntilMs = 0L
        manualSeekRestartMediaItemIndex = -1
        clearManualSeekRevealSuppression()
    }

    private fun clearManualSeekRevealSuppression() {
        manualSeekRevealSuppressUntilMs = 0L
        manualSeekRevealSongId = -1L
        manualSeekRevealNonceAtSeek = -1L
    }

    /**
     * Reveal-decision guard for the player: true (once) when a
     * same-song scheme that would reveal follows a manual seek to
     * the start. Consumes the token so a later genuine restart
     * of the same song reveals normally.
     */
    fun consumeManualSeekRevealSuppression(
        songId: Long,
        schemeRevealNonce: Long
    ): Boolean {
        val armed = manualSeekRevealSuppressUntilMs > 0L &&
            SystemClock.uptimeMillis() < manualSeekRevealSuppressUntilMs &&
            songId != -1L &&
            songId == manualSeekRevealSongId &&
            schemeRevealNonce <= manualSeekRevealNonceAtSeek + 1L
        if (armed) {
            clearManualSeekRevealSuppression()
        }
        return armed
    }

    /**
     * Whether the published queue/position mapping still matches the
     * controller's timeline. Queue edits reach the UI through a
     * ~150ms debounce, so for a short window the mapping describes
     * the previous order: acting on it (tap/swipe/remove/move) hit
     * the wrong entry. Size must match and, when both ids are
     * numeric song ids, the entry at the mapped index must be the
     * song the UI shows at [visualPosition].
     */
    private fun isMappingFresh(
        controller: MediaController,
        visualPosition: Int
    ): Boolean {
        if (queue.size != controller.mediaItemCount) return false
        val song = queue.getOrNull(visualPosition) ?: return false
        val index = position.getIndexForPosition(visualPosition)
        if (index !in 0 until controller.mediaItemCount) return false
        val mediaId = controller.getMediaItemAt(index).mediaId.toLongOrNull()
        return mediaId == null || mediaId == song.id
    }

    /**
     * Seeks to the queue entry at visual [newPosition]. Returns
     * false when no seek was issued (no controller, idle with no
     * timeline to seek in, or the position maps outside the
     * timeline), so callers do not apply the target song's colors
     * for a change that never happens. Buffering and ended still
     * seek fine in ExoPlayer, so cover swipe and queue tap keep
     * working there instead of snapping back.
     */
    fun playSongAt(newPosition: Int): Boolean {
        val controller = mediaController ?: return false
        if (controller.playbackState == Player.STATE_IDLE) return false
        if (controller.currentTimeline.isEmpty) return false
        val index = position.getIndexForPosition(newPosition)
        if (index !in 0 until controller.mediaItemCount) return false
        if (!isMappingFresh(controller, newPosition)) return false
        // Already on this entry: seekToDefaultPosition would
        // restart the song from 0. A cover re-selection after a
        // shuffle toggle / queue reorder must leave playback
        // position untouched.
        if (index == controller.currentMediaItemIndex) return true
        controller.seekToDefaultPosition(index)
        return true
    }

    fun playMediaItem(mediaItem: MediaItem, shuffleMode: Boolean = false) {
        mediaController?.let { controller ->
            controller.shuffleModeEnabled = shuffleMode
            controller.setMediaItem(mediaItem, true)
            controller.prepare()
            controller.play()
        }
    }

    fun playMediaId(mediaId: String, shuffleMode: Boolean = false) {
        playMediaItem(
            mediaItem = MediaItem.Builder()
                .setMediaId(mediaId)
                .build(),
            shuffleMode = shuffleMode
        )
    }

    fun openQueue(
        queue: List<Song>,
        position: Int = 0,
        startPlaying: Boolean = true,
        shuffleMode: OpenShuffleMode = OpenShuffleMode.Remember
    ): Job {
        val generation = openQueueGeneration.incrementAndGet()
        openQueueJob?.cancel()
        if (mediaController == null) {
            pendingOpenQueue =
                PendingOpenQueue(queue, position, startPlaying, shuffleMode)
        }
        return viewModelScope.launch {
            val controller = mediaController ?: return@launch
            var shuffleModeEnabled = controller.shuffleModeEnabled
            if (!runCatching { preferences.getBoolean(REMEMBER_SHUFFLE_MODE, true) }.getOrDefault(true)) {
                shuffleModeEnabled = false
            }
            val mediaItems = withContext(IO) { queue.toMediaItems() }
            // A newer tap superseded this request while converting.
            if (generation != openQueueGeneration.get()) return@launch
            if (mediaController !== controller) return@launch
            val shuffleMode = when (shuffleMode) {
                OpenShuffleMode.On -> true
                OpenShuffleMode.Off -> false
                OpenShuffleMode.Remember -> shuffleModeEnabled
            }
            if (mediaItems.isNotEmpty()) {
                controller.shuffleModeEnabled = shuffleMode
                controller.setMediaItems(
                    mediaItems,
                    position.coerceIn(0, mediaItems.lastIndex),
                    C.TIME_UNSET
                )
                controller.playWhenReady = startPlaying
                controller.prepare()
            }
        }.also { openQueueJob = it }
    }

    fun openAndShuffleQueue(queue: List<Song>): Job {
        val generation = openQueueGeneration.incrementAndGet()
        openQueueJob?.cancel()
        if (mediaController == null) {
            // Mirror openQueue: keep the request and replay it on
            // connect, replacing any older pending request.
            // Without this, a shuffle tap before the controller
            // connected was dropped and the older pending queue
            // replayed instead.
            pendingOpenQueue = PendingOpenQueue(
                queue = queue,
                position = 0,
                startPlaying = true,
                shuffleMode = OpenShuffleMode.On,
                shufflePlay = true
            )
        }
        return viewModelScope.launch {
            val controller = mediaController ?: return@launch
            val mediaItems = withContext(IO) { queue.toMediaItems() }
            // A newer tap superseded this request while converting.
            if (generation != openQueueGeneration.get()) return@launch
            // The captured controller may have been released and
            // replaced while converting; applying to it would
            // lose the queue (or play it on a dead session), but
            // dropping the request loses the user's shuffle tap.
            // Retry once on the replacement controller, or keep
            // it pending if currently disconnected (replayed by
            // setMediaController on connect).
            if (mediaController !== controller) {
                if (mediaController != null) {
                    openAndShuffleQueue(queue)
                } else {
                    pendingOpenQueue = PendingOpenQueue(
                        queue = queue,
                        position = 0,
                        startPlaying = true,
                        shuffleMode = OpenShuffleMode.On,
                        shufflePlay = true
                    )
                }
                return@launch
            }
            if (mediaItems.isNotEmpty()) {
                controller.shuffleModeEnabled = true
                controller.setMediaItems(mediaItems, true)
                controller.prepare()
                controller.play()
            }
        }.also { openQueueJob = it }
    }

    fun openShuffle(
        providers: List<SongProvider>,
        mode: GroupShuffleMode,
        sortMode: SongSortMode
    ) = liveData {
        val mediaItems = withContext(IO) {
            shuffleManager.shuffleByProvider(providers, mode, sortMode).toMediaItems()
        }
        val controller = mediaController
        if (mediaItems.isNotEmpty() && controller != null) {
            controller.shuffleModeEnabled = true
            val resultFuture = controller.sendCustomCommand(
                SessionCommand(Playback.SET_UNSHUFFLED_ORDER, Bundle.EMPTY),
                Bundle.EMPTY
            )
            val result = runCatching { resultFuture.await() }
                .getOrDefault(SessionResult(SessionError.ERROR_UNKNOWN))
            if (result.resultCode == SessionResult.RESULT_SUCCESS &&
                mediaController === controller
            ) {
                controller.setMediaItems(mediaItems)
                controller.prepare()
                controller.play()
                emit(true)
            } else {
                emit(false)
            }
        } else {
            emit(false)
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun openSpecialShuffle(songs: List<Song>, mode: SpecialShuffleMode) = viewModelScope.launch {
        if (shuffleOperationState.value.isIdle) {
            _shuffleOperationState.value = ShuffleOperationState(mode, ShuffleOperationState.Status.InProgress)
            try {
            val mediaItems = withContext(IO) {
                shuffleManager.applySmartShuffle(songs, mode).toMediaItems()
            }
            if (mediaItems.isNotEmpty()) {
                mediaController?.let { controller ->
                    controller.shuffleModeEnabled = true
                    val resultFuture = controller.sendCustomCommand(
                        SessionCommand(Playback.SET_UNSHUFFLED_ORDER, Bundle.EMPTY),
                        Bundle.EMPTY
                    )
                    val result = runCatching { resultFuture.await() }
                        .getOrDefault(SessionResult(SessionError.ERROR_UNKNOWN))
                    if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                        controller.setMediaItems(mediaItems, true)
                        controller.prepare()
                        controller.play()
                    }
                }
            }
            } finally {
                // Also on cancellation/failure: a stuck InProgress
                // state blocked every later special shuffle.
                _shuffleOperationState.value = ShuffleOperationState()
            }
        }
    }

    fun openPlaylist(
        playlist: PlaylistEntity,
        startPlaying: Boolean = true,
        shuffleMode: OpenShuffleMode = OpenShuffleMode.Off
    ) = viewModelScope.launch {
        val songs = withContext(IO) {
            repository.playlistSongs(playlist.playListId).toSongs()
        }
        openQueue(songs, startPlaying = startPlaying, shuffleMode = shuffleMode)
    }

    fun openSongs(
        position: Int,
        songs: List<Song>,
        behavior: SongClickBehavior
    ) = viewModelScope.launch {
        when (behavior) {
            SongClickBehavior.PlayWholeList -> openQueue(songs, position)

            SongClickBehavior.PlayOnlyThisSong -> {
                val selectedSong = songs.getOrNull(position)
                if (selectedSong != null) {
                    openQueue(listOf(selectedSong))
                }
            }

            SongClickBehavior.QueueNext -> {
                val selectedSong = songs.getOrNull(position)
                if (selectedSong != null) {
                    queueNext(selectedSong)
                }
            }

            SongClickBehavior.EnqueueAtEnd -> {
                val selectedSong = songs.getOrNull(position)
                if (selectedSong != null) {
                    enqueue(selectedSong)
                }
            }
        }
    }

    fun queueNext(song: Song) {
        mediaController?.let { controller ->
            if (controller.currentTimeline.isEmpty) {
                openQueue(listOf(song), startPlaying = false)
            } else {
                var nextIndex = position.getIndexForPosition(position.next)
                if (nextIndex !in 0..controller.mediaItemCount) {
                    nextIndex = controller.mediaItemCount
                }
                controller.addMediaItem(nextIndex, song.toMediaItem())
            }
        }
    }

    fun queueNext(songs: List<Song>) {
        mediaController?.let { controller ->
            if (controller.currentTimeline.isEmpty) {
                openQueue(songs, startPlaying = false)
            } else {
                var nextIndex = position.getIndexForPosition(position.next)
                if (nextIndex !in 0..controller.mediaItemCount) {
                    nextIndex = controller.mediaItemCount
                }
                controller.addMediaItems(nextIndex, songs.toMediaItems())
            }
        }
    }

    fun enqueue(song: Song, toPosition: Int = -1) {
        mediaController?.let { controller ->
            if (controller.currentTimeline.isEmpty) {
                openQueue(listOf(song), startPlaying = false)
            } else {
                val toIndex = position.getIndexForPosition(toPosition)
                if (toPosition >= 0 &&
                    toIndex in 0..controller.mediaItemCount
                ) {
                    controller.addMediaItem(toIndex, song.toMediaItem())
                } else {
                    controller.addMediaItem(song.toMediaItem())
                }
            }
        }
    }

    fun enqueue(songs: List<Song>) {
        mediaController?.let { controller ->
            if (controller.currentTimeline.isEmpty) {
                openQueue(songs, startPlaying = false)
            } else {
                controller.addMediaItems(songs.toMediaItems())
            }
        }
    }

    fun clearQueue(behavior: QueueClearingBehavior = Preferences.clearQueueAction) {
        when (behavior) {
            QueueClearingBehavior.RemoveAllSongs -> {
                mediaController?.clearMediaItems()
            }

            QueueClearingBehavior.RemoveAllSongsExceptCurrentlyPlaying -> {
                mediaController?.let { controller ->
                    if (controller.mediaItemCount > 1) {
                        val currentItem = controller.currentMediaItemIndex
                        if (currentItem == C.INDEX_UNSET) return
                        if (currentItem == 0) {
                            controller.removeMediaItems(1, controller.mediaItemCount)
                        } else {
                            controller.removeMediaItems(0, currentItem)
                            if (controller.mediaItemCount > 1) {
                                controller.removeMediaItems(1, controller.mediaItemCount)
                            }
                        }
                    }
                }
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun stopAt(stopPosition: Int) = viewModelScope.launch {
        mediaController?.let { controller ->
            if (stopPosition in queue.indices &&
                isMappingFresh(controller, stopPosition)
            ) {
                val stopIndex = position.getIndexForPosition(stopPosition)
                if (stopIndex !in 0 until controller.mediaItemCount) {
                    return@let
                }
                val mediaItem = controller.getMediaItemAt(stopIndex)
                val resultFuture = controller.sendCustomCommand(
                    SessionCommand(
                        Playback.SET_STOP_POSITION,
                        Bundle().apply {
                            putInt("index", stopIndex)
                        }
                    ),
                    Bundle.EMPTY
                )
                val result = runCatching { resultFuture.await() }
                    .getOrDefault(SessionResult(SessionError.ERROR_UNKNOWN))
                if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                    val canceled = result.extras.getBoolean("canceled", false)
                    _stopAfterPosition.send(mediaItem.mediaMetadata.title?.toString() to canceled)
                } else {
                    _stopAfterPosition.send(null to false)
                }
            }
        }
    }

    fun moveSong(fromPosition: Int, toPosition: Int) {
        val controller = mediaController ?: return
        if (fromPosition !in queue.indices || toPosition !in queue.indices) return
        // Both ends must be fresh: a stale destination mapping
        // dropped the song at the wrong timeline index even when
        // the dragged entry itself was mapped correctly.
        if (!isMappingFresh(controller, fromPosition) ||
            !isMappingFresh(controller, toPosition)
        ) return
        val fromIndex = position.getIndexForPosition(fromPosition)
        val toIndex = position.getIndexForPosition(toPosition)
        if (fromIndex !in 0 until controller.mediaItemCount ||
            toIndex !in 0 until controller.mediaItemCount
        ) return
        controller.moveMediaItem(fromIndex, toIndex)
    }

    fun moveToNextPosition(fromPosition: Int) {
        moveSong(fromPosition, position.next)
    }

    fun removePosition(positionToRemove: Int) {
        val controller = mediaController ?: return
        if (positionToRemove !in queue.indices) return
        if (!isMappingFresh(controller, positionToRemove)) return
        val index = position.getIndexForPosition(positionToRemove)
        if (index !in 0 until controller.mediaItemCount) return
        controller.removeMediaItem(index)
    }

    fun restorePlayback() = viewModelScope.launch {
        mediaController?.let { controller ->
            if (!controller.playWhenReady) {
                val resultFuture = controller.sendCustomCommand(
                    SessionCommand(Playback.RESTORE_PLAYBACK, Bundle.EMPTY),
                    Bundle.EMPTY
                )
                val result = runCatching { resultFuture.await() }
                    .getOrDefault(SessionResult(SessionError.ERROR_UNKNOWN))
                if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                    controller.playWhenReady = true
                }
            }
        }
    }

    fun generatePlayerScheme(
        context: Context,
        mode: PlayerColorScheme.Mode,
        color: PaletteColor,
        songId: Long = -1L,
        queueIndex: Int = -1
    ) {
        // An untagged request is for the current entry (style switch
        // regeneration): resolve its tags now, at request time.
        // Publishing an untagged scheme would leave the player
        // guessing whether it belongs to the current song, which
        // both missed reveals and revealed on style switches.
        val currentPosition = position
        val taggedSongId = songId.takeIf { it != -1L }
            ?: queue.getOrNull(currentPosition.current)?.id
            ?: currentSong.id
        val taggedQueueIndex = queueIndex.takeIf { it != -1 }
            ?: currentPosition.getIndexForPosition(currentPosition.current)
        // File identity for the tagged entry: ids repeat
        // across volumes, so consumers keying colors by
        // file need path + volume on the scheme itself.
        val taggedSong = queue.getOrNull(currentPosition.current)
            ?.takeIf { it.id == taggedSongId }
            ?: currentSong.takeIf { it.id == taggedSongId }
            ?: queue.firstOrNull { it.id == taggedSongId }
        val taggedDataPath = taggedSong?.data ?: ""
        val taggedVolumeName = taggedSong?.volumeName
        val requestKey = SchemeRequestKey(
            mode = mode,
            songId = taggedSongId,
            songDataPath = taggedDataPath,
            songVolumeName = taggedVolumeName,
            queueIndex = taggedQueueIndex,
            // AppTheme colors do not read the palette at all.
            backgroundColor = if (mode == PlayerColorSchemeMode.AppTheme) 0
                else color.backgroundColor,
            primaryColor = if (mode == PlayerColorSchemeMode.AppTheme) 0
                else color.primaryColor,
            primaryTextColor = if (mode == PlayerColorSchemeMode.AppTheme) 0
                else color.primaryTextColor,
            secondaryTextColor = if (mode == PlayerColorSchemeMode.AppTheme) 0
                else color.secondaryTextColor,
            isNightMode = context.isNightMode,
            isMaterialYouTheme = Preferences.isMaterialYouTheme,
            generalTheme = Preferences.generalTheme,
            themeSurfaceColor = if (mode == PlayerColorSchemeMode.AppTheme ||
                mode == PlayerColorSchemeMode.SimpleColor
            ) {
                context.surfaceColor()
            } else {
                0
            },
            themePrimaryColor = if (mode == PlayerColorSchemeMode.AppTheme) {
                context.primaryColor()
            } else {
                0
            },
            systemContrast = context.systemContrast,
            blurRadius = runCatching { preferences.getInt(PLAYER_BLUR_RADIUS, -1) }.getOrDefault(-1)
        )
        // Generation increment, pending state, dedupe check and the
        // job cancel/assign all happen under the lock, so concurrent
        // callers cannot interleave: a generation publishing on
        // Dispatchers.Default either sees this request as newer and
        // drops its scheme, or has already published before it, and
        // schemeJob always points at the latest request's job.
        synchronized(schemeLock) {
            // Same generation inputs, only the entry tags changed
            // (queue reorder shifting the index, duplicate entry,
            // new queue with an identical palette): the published
            // scheme's colors are already exactly what generation
            // would produce, so retag a copy — carrying any
            // unpublished nonce bump — instead of regenerating.
            val lastKey = lastSchemeRequestKey
            val existingScheme = colorScheme
            if (pendingSchemeMode == null && lastSchemeRequestPublished &&
                lastKey != null &&
                requestKey.copy(
                    songId = lastKey.songId,
                    songDataPath = lastKey.songDataPath,
                    songVolumeName = lastKey.songVolumeName,
                    queueIndex = lastKey.queueIndex
                ) == lastKey &&
                existingScheme != PlayerColorScheme.Unspecified &&
                existingScheme.mode == lastKey.mode &&
                existingScheme.songId == lastKey.songId &&
                existingScheme.songDataPath == lastKey.songDataPath &&
                existingScheme.songVolumeName == lastKey.songVolumeName &&
                existingScheme.queueIndex == lastKey.queueIndex
            ) {
                lastSchemeRequestKey = requestKey
                if (existingScheme.songId != taggedSongId ||
                    existingScheme.songDataPath != taggedDataPath ||
                    existingScheme.songVolumeName != taggedVolumeName ||
                    existingScheme.queueIndex != taggedQueueIndex ||
                    existingScheme.revealNonce != revealNonceCounter
                ) {
                    _colorScheme.value = existingScheme.copy(
                        songId = taggedSongId,
                        songDataPath = taggedDataPath,
                        songVolumeName = taggedVolumeName,
                        queueIndex = taggedQueueIndex,
                        revealNonce = revealNonceCounter
                    )
                }
                return
            }
            if (requestKey == lastSchemeRequestKey) {
                val existing = colorScheme
                when {
                    // Identical request already generating: it will
                    // publish for this entry, nothing to redo. This
                    // is the every-queue-emission re-request path.
                    pendingSchemeMode != null -> return
                    // Identical request already published and the
                    // nonce is in sync: skip regeneration entirely.
                    lastSchemeRequestPublished &&
                        existing != PlayerColorScheme.Unspecified &&
                        existing.mode == mode &&
                        existing.songId == taggedSongId &&
                        existing.songDataPath == taggedDataPath &&
                        existing.songVolumeName == taggedVolumeName &&
                        existing.queueIndex == taggedQueueIndex &&
                        existing.revealNonce == revealNonceCounter -> return
                    // Published, but a restart/queue-replace bump is
                    // still unpublished: carry it on a copy instead
                    // of regenerating the same colors.
                    lastSchemeRequestPublished &&
                        existing != PlayerColorScheme.Unspecified &&
                        existing.mode == mode &&
                        existing.songId == taggedSongId &&
                        existing.songDataPath == taggedDataPath &&
                        existing.songVolumeName == taggedVolumeName &&
                        existing.queueIndex == taggedQueueIndex -> {
                        _colorScheme.value =
                            existing.copy(revealNonce = revealNonceCounter)
                        return
                    }
                    // Otherwise the last identical request failed or
                    // its scheme was replaced: fall through and retry.
                }
            }
            lastSchemeRequestKey = requestKey
            lastSchemeRequestPublished = false
            pendingSchemeMode = mode
            pendingSchemeSongId = taggedSongId
            pendingSchemeQueueIndex = taggedQueueIndex
            val generation = schemeGeneration.incrementAndGet()
            schemeJob?.cancel()
            schemeJob = viewModelScope.launch(Dispatchers.Default) {
                try {
                    generateScheme(
                        context, mode, color, taggedSongId,
                        taggedDataPath, taggedVolumeName,
                        taggedQueueIndex, generation
                    )
                } finally {
                    // A completed job retained the captured Activity
                    // context for as long as the ViewModel lived.
                    val thisJob = currentCoroutineContext()[Job]
                    synchronized(schemeLock) {
                        if (schemeJob === thisJob) {
                            schemeJob = null
                        }
                    }
                }
            }
        }
    }

    private suspend fun generateScheme(
        context: Context,
        mode: PlayerColorScheme.Mode,
        color: PaletteColor,
        songId: Long,
        songDataPath: String,
        songVolumeName: String?,
        queueIndex: Int,
        generation: Long,
        retryCount: Int = 0
    ) {
        if (generation != schemeGeneration.get()) return
        // AppTheme fast path, checked and published atomically
        // under the lock: checking mode/token validity outside
        // it raced repeat nonce bumps and theme changes, and
        // could retag a scheme that was no longer current.
        val handledByFastPath = synchronized(schemeLock) {
            val existing = colorScheme
            if (mode != PlayerColorSchemeMode.AppTheme ||
                existing.mode != PlayerColorSchemeMode.AppTheme ||
                !existing.appThemeToken.isValid(context) ||
                generation != schemeGeneration.get()
            ) {
                false
            } else {
                // The AppTheme colors do not depend on the song,
                // so no regeneration is needed — but the song
                // tag must still follow the song. Otherwise it
                // goes stale, and a later switch to an enhanced
                // mode for the current song looks like a song
                // change and reveals even though the user only
                // changed the style. The nonce comes from the
                // counter, carrying any restart bump that landed
                // while this request was in flight.
                if (songId != existing.songId ||
                    songDataPath != existing.songDataPath ||
                    songVolumeName != existing.songVolumeName ||
                    queueIndex != existing.queueIndex ||
                    existing.revealNonce != revealNonceCounter
                ) {
                    _colorScheme.value = existing.copy(
                        songId = songId,
                        songDataPath = songDataPath,
                        songVolumeName = songVolumeName,
                        queueIndex = queueIndex,
                        revealNonce = revealNonceCounter
                    )
                }
                pendingSchemeMode = null
                lastSchemeRequestPublished = true
                true
            }
        }
        if (handledByFastPath) return

        val scheme = try {
            // A hung generation (palette extraction can block on a
            // bad bitmap) otherwise left the previous song's colors
            // up forever with no retry: time it out and fall into
            // the same one-retry path as a failure. The blocked
            // thread itself cannot be interrupted, but its result
            // is dropped by the generation check.
            withTimeoutOrNull(SCHEME_GENERATION_TIMEOUT_MS) {
                PlayerColorScheme.autoColorScheme(context, color, mode)
            } ?: throw IllegalStateException("Color scheme generation timed out")
        } catch (e: CancellationException) {
            // Superseded by a newer request (or the scope is
            // clearing): not a generation failure, and the newer
            // request owns the pending state and the nonce.
            synchronized(schemeLock) {
                if (generation == schemeGeneration.get()) {
                    pendingSchemeMode = null
                }
            }
            throw e
        } catch (e: Throwable) {
            // Errors (e.g. OOM in palette extraction) escaped the old
            // Exception catch and left pendingSchemeMode set, which
            // deduped away every later identical request.
            if (e is VirtualMachineError || e is ThreadDeath) {
                synchronized(schemeLock) {
                    if (generation == schemeGeneration.get()) {
                        pendingSchemeMode = null
                    }
                }
                throw e
            }
            Log.e(TAG, "Failed to load color scheme", e)
            // One delayed retry while this request is still the
            // latest: a transient generation failure otherwise
            // leaves the previous song's colors up until some
            // unrelated event re-requests the scheme (and loses a
            // new-queue reveal). The pending state stays set
            // across the delay so identical re-requests dedupe
            // into this retry instead of starting parallel work.
            if (retryCount == 0 && generation == schemeGeneration.get()) {
                delay(SCHEME_RETRY_DELAY_MS)
                val stillLatest = synchronized(schemeLock) {
                    generation == schemeGeneration.get() &&
                        pendingSchemeMode == mode &&
                        pendingSchemeSongId == songId &&
                        pendingSchemeQueueIndex == queueIndex
                }
                if (stillLatest) {
                    generateScheme(
                        context, mode, color, songId,
                        songDataPath, songVolumeName, queueIndex,
                        generation, retryCount = 1
                    )
                    return
                }
            }
            synchronized(schemeLock) {
                if (generation == schemeGeneration.get()) {
                    pendingSchemeMode = null
                    // Roll the nonce counter back to the
                    // published scheme: a restart bump left
                    // unpublished for this generation must not
                    // surface on a later style switch as a
                    // reveal. The colors never changed, so the
                    // restart is consumed silently.
                    revealNonceCounter = colorScheme.revealNonce
                }
            }
            return
        }
        synchronized(schemeLock) {
            // A newer request arrived while this scheme was
            // generating: drop it instead of overwriting the
            // newer song's scheme. The check and the publish
            // are atomic with the generation increment and
            // with repeat nonce bumps, so neither a newer
            // request nor a repeat restart can slip between
            // them and be overwritten. The nonce comes from
            // the counter, carrying any repeat that landed
            // while this scheme was generating.
            if (generation == schemeGeneration.get()) {
                pendingSchemeMode = null
                lastSchemeRequestPublished = true
                _colorScheme.value = scheme.copy(
                    songId = songId,
                    songDataPath = songDataPath,
                    songVolumeName = songVolumeName,
                    queueIndex = queueIndex,
                    revealNonce = revealNonceCounter
                )
            }
        }
    }

    companion object {
        private const val TAG = "PlayerViewModel"
        // Seek-restart detection: from well into the song (past
        // ExoPlayer's default 3s seek-to-previous threshold) back
        // to effectively the start.
        private const val RESTART_SEEK_FROM_MS = 3000L
        private const val RESTART_SEEK_TO_MS = 1000L
        // How long a manual seek-to-start marker stays valid while
        // waiting for its position discontinuity. Previous/next
        // taps clear it immediately, so the window only matters
        // for seeks that never produce a restart discontinuity.
        private const val MANUAL_SEEK_SUPPRESS_MS = 3000L
        private const val SCHEME_RETRY_DELAY_MS = 600L
        private const val SCHEME_GENERATION_TIMEOUT_MS = 10_000L
    }
}
