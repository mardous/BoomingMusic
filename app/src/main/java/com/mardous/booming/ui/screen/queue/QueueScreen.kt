/*
 * Copyright (c) 2026 Christians Martínez Alvarado
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.mardous.booming.ui.screen.queue

import android.annotation.SuppressLint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.preference.PreferenceManager
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.mardous.booming.R
import com.mardous.booming.core.MediaEventBus
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.palette.PaletteProcessor
import com.mardous.booming.extensions.isNightMode
import com.mardous.booming.core.model.player.PlayerColorScheme
import com.mardous.booming.data.model.QueueSong
import com.mardous.booming.data.model.Song
import com.mardous.booming.extensions.media.displayArtistName
import com.mardous.booming.extensions.media.songCountStr
import com.mardous.booming.extensions.media.songInfo
import com.mardous.booming.extensions.media.songsDurationStr
import com.mardous.booming.extensions.observeKeyAsState
import com.mardous.booming.extensions.showToast
import com.mardous.booming.extensions.utilities.buildInfoString
import com.mardous.booming.playback.QUEUE_DEBOUNCE
import com.mardous.booming.ui.adapters.PlayingIndicatorState
import com.mardous.booming.ui.adapters.playingIndicatorState
import androidx.core.graphics.ColorUtils
import com.mardous.booming.ui.component.compose.BottomSheetDialogSurface
import com.mardous.booming.ui.component.compose.MediaImage
import com.mardous.booming.ui.component.compose.ObserveAsEvent
import com.mardous.booming.ui.component.compose.SmallHeader
import com.mardous.booming.ui.component.compose.menu.MenuDefaults
import com.mardous.booming.ui.component.compose.menu.MenuItem
import com.mardous.booming.ui.component.compose.menu.OverflowMenu
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.util.LOCKED_QUEUE
import com.mardous.booming.util.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import my.nanihadesuka.compose.LazyColumnScrollbar
import my.nanihadesuka.compose.ScrollbarSettings
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinActivityViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

@SuppressLint("LocalContextGetResourceValueCall")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    onAddToPlaylistClick: (List<Song>) -> Unit,
    onDeleteSongClick: (Song) -> Unit,
    onShareClick: (Song) -> Unit,
    onDetailsClick: (Song) -> Unit,
    playerViewModel: PlayerViewModel = koinActivityViewModel()
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current

    val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
    val coroutineScope = rememberCoroutineScope()

    val themeColors = MaterialTheme.colorScheme

    val isPlaying by playerViewModel.isPlayingFlow.collectAsStateWithLifecycle()
    val playWhenReady by playerViewModel.playWhenReadyFlow.collectAsStateWithLifecycle()
    val playbackState by playerViewModel.playbackStateFlow.collectAsStateWithLifecycle()
    val colorScheme by playerViewModel.colorSchemeFlow.collectAsStateWithLifecycle()
    val currentSong by playerViewModel.currentSongFlow.collectAsStateWithLifecycle()
    // Latest current song for precompute jobs that finish
    // after the song has already changed (cache eviction
    // below must never drop the new current song's color).
    val latestCurrentSongId by rememberUpdatedState(currentSong.id)

    // Queue indicator rules: only actually-playing animates;
    // paused/buffering/song-change settles to all-small bars;
    // ended removes the highlight entirely (idle with a
    // current song still shows it, as paused/buffering).
    val indicatorState = playingIndicatorState(playbackState, isPlaying, playWhenReady)
    val indicatorActive = indicatorState != PlayingIndicatorState.NONE
    val indicatorBackground = themeColors.primaryContainer.toArgb()
    // Null = pending: in Material You / Vibrant (and Enhanced)
    // modes, while the new song's scheme is still being
    // generated and no cached/precomputed color is ready, the
    // row keeps the default/content color (title and EQ)
    // instead of painting blue and then jumping to the real
    // color — the blue blink. Blue is only the final color
    // in the other modes (resolve returns it directly), where
    // it needs no preload and cannot blink. The real color
    // replaces the default as soon as the scheme for this
    // song arrives, and is cached by song+mode+background
    // for the next replay.
    val highlightColorCache = remember {
        mutableMapOf<List<Any>, Int>()
    }
    // Bumped when a precomputed color lands in the cache above
    // (a plain map write does not recompose), so a row showing
    // the pending default color repaints with the real color
    // right away.
    var highlightCacheVersion by remember { mutableStateOf(0) }
    // Cover edits (tag editor) arrive as a history list on
    // the bus; the collector below evicts only the affected
    // entries. Queue's cache is composition-scoped, so the
    // last handled edit version is remembered here too:
    // edits already handled do not evict/recompute again
    // on every history emission. staleScheme is the scheme
    // instance current when an edit hit the current song:
    // generated from the old cover, so while it is still
    // the published scheme (identity check) its color must
    // not repaint the row or be re-stored into the evicted
    // cache — pending default / recomputed color instead,
    // until a fresh scheme instance arrives.
    val mediaEventBus: MediaEventBus = koinInject()
    // -1 = unseeded: seeded from the newest history entry
    // on first emission (fresh composition, empty cache,
    // loads current art anyway).
    var lastSeenCoverArtVersion by remember { mutableStateOf(-1L) }
    var staleScheme by remember {
        mutableStateOf<PlayerColorScheme?>(null)
    }
    // In-flight precompute jobs by cache key, so stale
    // ones (old mode, rows scrolled away from) can be
    // cancelled instead of queueing ahead of the colors
    // about to be shown.
    val precomputeJobs = remember {
        mutableMapOf<List<Any>, Job>()
    }
    // Bookkeeping for priority promotion and cap refill
    // (this screen's own copy): what each job computes,
    // its launch order, whether it holds a semaphore
    // permit already, and whether it launched with
    // priority. The backlog holds cap-dropped targets in
    // launch order so a finishing job can refill the
    // freed slot instead of the tail waiting for the next
    // scroll/song change. Plain remembered maps, written
    // from effects and job completions on the main
    // thread, never read during composition.
    val precomputeTargets = remember {
        mutableMapOf<List<Any>, QueuePrecomputeTarget>()
    }
    val precomputeSequences = remember {
        mutableMapOf<List<Any>, Long>()
    }
    val runningPrecomputeJobs = remember {
        mutableMapOf<List<Any>, Job>()
    }
    val priorityPrecomputeKeys = remember {
        mutableSetOf<List<Any>>()
    }
    val precomputeBacklog = remember {
        mutableMapOf<List<Any>, QueuePrecomputeTarget>()
    }
    val nextPrecomputeSequence = remember { mutableStateOf(0L) }
    val refillingPrecomputeBacklog = remember {
        mutableStateOf(false)
    }
    // Palette extraction is CPU work; cap it so a settled queue
    // does not flood Dispatchers.Default.
    val precomputeSemaphore = remember { Semaphore(3) }
    val preferredMode = Preferences.getNowPlayingColorSchemeMode(
        Preferences.nowPlayingScreen
    )
    // Cache key: (songId, mode, background,
    // rawDateModified, night, data). Data last: MediaStore
    // ids can collide across volumes, so the file path
    // keeps another volume's same-id song from hitting
    // this color; key[0] stays the song id for cover-edit
    // eviction below.
    val highlightCacheKey = listOf<Any>(
        currentSong.id, preferredMode, indicatorBackground,
        currentSong.rawDateModified, context.isNightMode,
        currentSong.data
    )
    // Latest values for precompute completions and the
    // cover-edit collector, which must act on the
    // song/key/mode current when they run, not the ones
    // captured at first composition.
    val latestHighlightCacheKey by rememberUpdatedState(
        highlightCacheKey
    )
    val latestCurrentSong by rememberUpdatedState(currentSong)
    val latestColorScheme by rememberUpdatedState(colorScheme)
    val latestPreferredMode by rememberUpdatedState(preferredMode)
    val latestIndicatorBackground by rememberUpdatedState(
        indicatorBackground
    )
    val latestIndicatorActive by rememberUpdatedState(indicatorActive)
    // Stale-scheme guard (see staleScheme above): only in
    // theme modes — blue modes resolve to exact blue
    // without reading the scheme, so they never pend.
    val schemeIsStale = staleScheme != null &&
        colorScheme === staleScheme &&
        (preferredMode == PlayerColorScheme.Mode.MaterialYou ||
            preferredMode ==
            PlayerColorScheme.Mode.MaterialYouEnhanced ||
            preferredMode == PlayerColorScheme.Mode.VibrantColor ||
            preferredMode ==
            PlayerColorScheme.Mode.VibrantColorEnhanced)
    val resolvedHighlightColor = if (indicatorActive &&
        !schemeIsStale
    ) {
        resolveQueueHighlightColor(
            colorScheme, currentSong.id, preferredMode, indicatorBackground
        )
    } else {
        null
    }
    LaunchedEffect(highlightCacheKey, resolvedHighlightColor) {
        if (resolvedHighlightColor != null &&
            colorScheme.mode == preferredMode &&
            colorScheme.songId == currentSong.id
        ) {
            storeQueueHighlightColor(
                highlightColorCache, highlightCacheKey,
                resolvedHighlightColor, currentSong.id
            )
        }
    }
    val highlightColor = resolvedHighlightColor
        ?: if (indicatorActive) {
            // Read the version so precompute completion recomposes.
            // Cache miss = pending: null paints the default
            // content color for title and EQ (see row below).
            highlightCacheVersion
            queueHighlightColorFromCache(
                highlightColorCache, highlightCacheKey
            )
        } else {
            null
        }
    // Atomic queue+position: collecting them separately recomposed
    // with the new queue at the old index after a reorder, moving
    // the current highlight to the wrong song for a frame.
    val queueState by playerViewModel.queueStateFlow.collectAsStateWithLifecycle()
    val position = queueState.position
    val playQueue = queueState.queue
    val repeatMode by playerViewModel.repeatModeFlow.collectAsStateWithLifecycle()
    val shuffleMode by playerViewModel.shuffleModeFlow.collectAsStateWithLifecycle()

    val queueLocked by sharedPreferences.observeKeyAsState(LOCKED_QUEUE, false)

    var shouldLocateCurrentTrackOnUpdate by remember { mutableStateOf(false) }
    var showLocateCurrentTrack by remember { mutableStateOf(false) }

    var reorderInfo by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var reorderingQueue by remember { mutableStateOf<List<QueueSong>?>(null) }

    // Queue own code: while dragging, rows show in the local
    // drag order, but position.current still points into the
    // published queue. Resolving the current row from that
    // index painted the highlight/EQ on whichever song sat at
    // the old position until drop. Resolve it by queue-entry
    // key instead (song id + timeline index, so duplicate
    // copies of the same song stay distinct), looked up in
    // the displayed order: the highlight then follows the
    // playing entry as it is dragged, or as another song is
    // dragged across it. Not dragging, displayed == published
    // and this is exactly position.current. -1 when there is
    // no current entry, or it is not in the displayed order
    // (queue replaced mid-drag): no row is highlighted rather
    // than highlighting the wrong song.
    val displayedQueue = reorderingQueue ?: playQueue
    val currentQueueKey = playQueue.getOrNull(position.current)?.key
    val displayedCurrentIndex = if (currentQueueKey == null) {
        -1
    } else {
        displayedQueue.indexOfFirst { it.key == currentQueueKey }
    }
    // Latest displayed current index for effects that must not
    // restart on every drag step (auto-locate below).
    val latestDisplayedCurrentIndex by rememberUpdatedState(displayedCurrentIndex)

    val listBottomPadding by animateDpAsState(
        targetValue = if (showLocateCurrentTrack) 96.dp else 16.dp,
        animationSpec = tween(200)
    )

    val listState = rememberLazyListState(position.current.coerceAtLeast(0))

    // Precompute the real highlight color for the visible queue
    // rows (plus a few neighbours, for next/auto-advance) before
    // any of them is tapped. Without this, a first-time song
    // paints the default color while its scheme generates
    // and then jumps to the real color.
    // Separate code in this screen on purpose, same as each list
    // adapter keeps its own: the shared controller that replaced
    // the Songs logic broke the Songs indicator while Search and
    // Queue kept working.
    val visibleQueueIndices by remember {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo.map { it.index }
        }
    }
    // Cancel precompute jobs that are no longer wanted
    // (old mode, rows scrolled away from): left running,
    // they hold semaphore permits and queue ahead of the
    // current row's color. This screen's own copy, like
    // the rest of its indicator code.
    fun cancelStaleQueuePrecomputeJobs(
        isStale: (List<Any>) -> Boolean
    ) {
        val staleKeys = precomputeJobs.keys.filter(isStale)
        for (key in staleKeys) {
            precomputeJobs.remove(key)?.cancel()
            precomputeTargets.remove(key)
            precomputeSequences.remove(key)
            runningPrecomputeJobs.remove(key)
            priorityPrecomputeKeys.remove(key)
        }
        // Cap-dropped targets go stale on the same axis:
        // refilling one after a mode/scroll change would
        // compute a color nobody is about to show.
        precomputeBacklog.keys.filter(isStale).forEach {
            precomputeBacklog.remove(it)
        }
    }
    fun launchQueuePrecompute(
        song: Song,
        cacheKey: List<Any>,
        mode: PlayerColorScheme.Mode,
        background: Int,
        priority: Boolean = false
    ) {
        if (song.id == -1L) {
            return
        }
        if (cacheKey in highlightColorCache) {
            precomputeBacklog.remove(cacheKey)
            return
        }
        val target = QueuePrecomputeTarget(song, mode, background)
        if (cacheKey in precomputeJobs) {
            // Already queued from an earlier batch (as a
            // visible row/neighbour): dedupe alone would
            // keep its old FIFO position in the semaphore
            // queue, so a skip/auto-advance would wait
            // behind the whole batch. A priority request
            // promotes it instead: cancel every
            // still-queued non-priority waiter (ahead of
            // it and behind it, or the relaunched job
            // would queue behind the ones that were
            // behind), relaunch the current song first,
            // then relaunch the displaced waiters in
            // their original order. Jobs already holding
            // a permit are never touched. After promotion
            // the current job is the earliest queued
            // waiter, so repeat effect restarts do not
            // promote (and churn) again.
            if (!priority || cacheKey in runningPrecomputeJobs) {
                return
            }
            val sequence = precomputeSequences[cacheKey] ?: return
            val queuedKeys = precomputeJobs.keys.filter { key ->
                key != cacheKey &&
                    key !in runningPrecomputeJobs &&
                    key !in priorityPrecomputeKeys
            }
            if (queuedKeys.none {
                    (precomputeSequences[it] ?: Long.MAX_VALUE) <
                        sequence
                }
            ) {
                return
            }
            val displaced = queuedKeys
                .sortedBy {
                    precomputeSequences[it] ?: Long.MAX_VALUE
                }
                .mapNotNull { key ->
                    precomputeTargets[key]?.let { key to it }
                }
            for (key in queuedKeys + cacheKey) {
                precomputeJobs.remove(key)?.cancel()
                precomputeTargets.remove(key)
                precomputeSequences.remove(key)
                priorityPrecomputeKeys.remove(key)
            }
            // Displaced waiters that hit the cap on
            // relaunch belong ahead of the older
            // cap-dropped backlog.
            val olderBacklog = precomputeBacklog.toMap()
            precomputeBacklog.clear()
            launchQueuePrecompute(
                song, cacheKey, mode, background, priority = true
            )
            for ((displacedKey, displacedTarget) in displaced) {
                launchQueuePrecompute(
                    displacedTarget.song, displacedKey,
                    displacedTarget.mode, displacedTarget.background
                )
            }
            for ((key, backlogTarget) in olderBacklog) {
                if (key !in precomputeBacklog) {
                    precomputeBacklog[key] = backlogTarget
                }
            }
            return
        }
        // Bound the queue, not just the concurrency: the
        // semaphore caps running jobs, but without this
        // cap each settled scroll position could queue a
        // fresh batch of waiters behind the previous one.
        // The current song launches with priority so the
        // cap can never block the color on screen; stale
        // cancellation in the effect below keeps the total
        // bounded. Dropped targets wait in the backlog
        // and refill as jobs finish, instead of needing
        // the next scroll/song change.
        if (!priority &&
            precomputeJobs.size >= QUEUE_PRECOMPUTE_MAX_JOBS
        ) {
            if (cacheKey !in precomputeBacklog) {
                precomputeBacklog[cacheKey] = target
            }
            return
        }
        precomputeBacklog.remove(cacheKey)
        // LAZY + assign-then-start, with completion cleanup:
        // a job cancelled before its body dispatched never
        // runs a finally, and its dedupe entry would block
        // that color for the rest of this composition.
        val job = coroutineScope.launch(start = CoroutineStart.LAZY) {
            try {
                val color = precomputeSemaphore.withPermit {
                    // Permit held from here: promotion must
                    // not cancel this job as a mere waiter.
                    runningPrecomputeJobs[cacheKey] =
                        currentCoroutineContext()[Job]!!
                    try {
                        computeQueueHighlightColor(
                            context, song, mode, background
                        )
                    } finally {
                        if (runningPrecomputeJobs[cacheKey] ===
                            currentCoroutineContext()[Job]
                        ) {
                            runningPrecomputeJobs.remove(cacheKey)
                        }
                    }
                }
                // Cancelled while palette work was blocking
                // (stale row/mode): do not cache or repaint
                // from a superseded job.
                ensureActive()
                if (color != null) {
                    // No clear-all eviction from precompute:
                    // scrolling would thrash the cache.
                    // LRU eviction when full (never the
                    // current song's or just-stored color), so the
                    // current row's precomputed color is
                    // always stored and cannot flip back
                    // to the pending default color.
                    storeQueueHighlightColor(
                        highlightColorCache, cacheKey, color,
                        latestCurrentSongId
                    )
                    // Only the landed color currently on
                    // screen needs a repaint; bumping for
                    // every visible-row/neighbour color
                    // recomposed the whole queue dozens of
                    // times during the first batch. Other
                    // rows read the cache when they become
                    // current (the song flow recomposes
                    // then).
                    if (cacheKey == latestHighlightCacheKey) {
                        highlightCacheVersion++
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Best-effort: the pending default color
                // and the scheme color still apply.
            }
        }
        precomputeJobs[cacheKey] = job
        precomputeTargets[cacheKey] = target
        precomputeSequences[cacheKey] = nextPrecomputeSequence.value++
        if (priority) {
            priorityPrecomputeKeys.add(cacheKey)
        }
        job.invokeOnCompletion {
            // Identity-checked: a cancelled old job must not
            // drop a newer job's dedupe entry. Then refill
            // the freed cap slot from the backlog; a
            // stale-cancelled job was already removed
            // above, so it only refills targets that are
            // still wanted.
            if (precomputeJobs[cacheKey] === job) {
                precomputeJobs.remove(cacheKey)
                precomputeTargets.remove(cacheKey)
                precomputeSequences.remove(cacheKey)
                priorityPrecomputeKeys.remove(cacheKey)
            }
            // Refill the freed cap slot from the backlog:
            // launch the oldest cap-dropped targets that
            // are still wanted (stale ones were pruned by
            // the batch/mode change that superseded them),
            // instead of the tail waiting for the next
            // scroll/song change. Only cap-dropped targets
            // ever enter the backlog, so a color that
            // computed to null or failed is not retried
            // here and refill cannot loop.
            if (!refillingPrecomputeBacklog.value &&
                coroutineScope.isActive
            ) {
                refillingPrecomputeBacklog.value = true
                try {
                    while (precomputeJobs.size <
                        QUEUE_PRECOMPUTE_MAX_JOBS &&
                        precomputeBacklog.isNotEmpty()
                    ) {
                        val (backlogKey, backlogTarget) =
                            precomputeBacklog.entries.first()
                        precomputeBacklog.remove(backlogKey)
                        if (backlogKey in highlightColorCache ||
                            backlogKey in precomputeJobs
                        ) {
                            continue
                        }
                        launchQueuePrecompute(
                            backlogTarget.song, backlogKey,
                            backlogTarget.mode,
                            backlogTarget.background
                        )
                    }
                } finally {
                    refillingPrecomputeBacklog.value = false
                }
            }
        }
        job.start()
    }
    // Cover-edit eviction, Queue's own copy: the tag
    // editor posts each in-place cover edit to the bus
    // history. Only entries for the edited songs are
    // evicted (key[0] is the song id; never a clear-all,
    // which would blink the current row back to pending),
    // their in-flight precompute jobs are cancelled so a
    // job started from the old cover cannot re-store its
    // color, and the current song's color is recomputed
    // right away if it was affected. Other affected rows
    // recompute on the next batch below (scroll/song
    // change), like any cache miss.
    LaunchedEffect(mediaEventBus) {
        mediaEventBus.coverArtChange.collect { history ->
            if (lastSeenCoverArtVersion < 0L) {
                lastSeenCoverArtVersion =
                    history.lastOrNull()?.version ?: 0L
                return@collect
            }
            val unseen = history.filter {
                it.version > lastSeenCoverArtVersion
            }
            if (unseen.isEmpty()) {
                return@collect
            }
            lastSeenCoverArtVersion = unseen.maxOf { it.version }
            val affectedSongIds = unseen
                .flatMap { it.songIds }.toSet()
            if (affectedSongIds.isEmpty()) {
                return@collect
            }
            fun isAffected(key: List<Any>): Boolean {
                return (key.firstOrNull() as? Long) in
                    affectedSongIds
            }
            highlightColorCache.keys.filter { isAffected(it) }
                .forEach { highlightColorCache.remove(it) }
            cancelStaleQueuePrecomputeJobs { isAffected(it) }
            val song = latestCurrentSong
            val currentAffected = song.id != -1L &&
                song.id in affectedSongIds
            if (currentAffected) {
                staleScheme = latestColorScheme
            }
            // Eviction is a plain map write; bump so a row
            // showing the evicted color repaints (pending
            // default, never the stale color).
            highlightCacheVersion++
            val mode = latestPreferredMode
            if (currentAffected && latestIndicatorActive &&
                (mode == PlayerColorScheme.Mode.MaterialYou ||
                    mode ==
                    PlayerColorScheme.Mode.MaterialYouEnhanced ||
                    mode == PlayerColorScheme.Mode.VibrantColor ||
                    mode ==
                    PlayerColorScheme.Mode.VibrantColorEnhanced)
            ) {
                launchQueuePrecompute(
                    song, latestHighlightCacheKey,
                    mode, latestIndicatorBackground,
                    priority = true
                )
            }
        }
    }
    // Keyed on the current song (via its cache key, which
    // also carries mode/background/night) and on whether
    // the indicator is active, not just on scroll/queue:
    // a skip or auto-advance while scrolled away from the
    // current row must restart this effect so the new
    // current song gets its immediate priority launch
    // below instead of waiting for the next scroll. The
    // keys cannot restart-loop: precompute completion
    // only bumps highlightCacheVersion, and the cache key
    // is a list compared by contents, so recomposition
    // alone never changes a key. Restarting also cancels
    // a batch still in its settle delay, so the batch
    // below always runs with the fresh current
    // song/key, never a stale captured one. This effect
    // never scrolls; auto-locate is a separate effect.
    LaunchedEffect(
        visibleQueueIndices, playQueue, preferredMode,
        indicatorBackground, highlightCacheKey, indicatorActive
    ) {
        // Other modes paint exact blue as their final color,
        // so there is nothing to precompute for them: drop
        // any theme-mode jobs still queued from before.
        if (preferredMode != PlayerColorScheme.Mode.MaterialYou &&
            preferredMode != PlayerColorScheme.Mode.MaterialYouEnhanced &&
            preferredMode != PlayerColorScheme.Mode.VibrantColor &&
            preferredMode != PlayerColorScheme.Mode.VibrantColorEnhanced
        ) {
            cancelStaleQueuePrecomputeJobs { true }
            return@LaunchedEffect
        }
        // Mode/background/night switch: cancel the old jobs
        // right away, before the settle delay below, so the
        // new mode's current color is not stuck behind the
        // stale queue. Cache keys are
        // (songId, mode, background, rawDateModified, night,
        // data).
        cancelStaleQueuePrecomputeJobs { key ->
            key.getOrNull(1) != preferredMode ||
                key.getOrNull(2) != indicatorBackground ||
                key.getOrNull(4) != context.isNightMode
        }
        // Current song first and immediately (dedupe makes
        // repeat effect restarts on scroll cheap): its
        // color is the one on screen and must not wait for
        // the scroll to settle or queue behind visible rows.
        if (indicatorActive && currentSong.id != -1L) {
            launchQueuePrecompute(
                currentSong, highlightCacheKey,
                preferredMode, indicatorBackground,
                priority = true
            )
        }
        // Debounced by the effect restarting on scroll: wait
        // until the list settles instead of extracting palettes
        // for every row that flies past.
        delay(150.milliseconds)
        if (visibleQueueIndices.isEmpty()) return@LaunchedEffect
        val from = (visibleQueueIndices.min() - 2).coerceAtLeast(0)
        val to = (visibleQueueIndices.max() + 3)
            .coerceAtMost(playQueue.size - 1)
        // Priority order: current song, then visible rows
        // in order, then neighbours.
        val orderedSongs = mutableListOf<Song>()
        // Identity is id + data: same-id songs from
        // different volumes are distinct colors, while
        // duplicate copies of one file still dedupe.
        val seenIdentities = mutableSetOf<Pair<Long, String>>()
        fun addSong(song: Song?) {
            if (song != null && song.id != -1L &&
                seenIdentities.add(song.id to song.data)
            ) {
                orderedSongs.add(song)
            }
        }
        if (indicatorActive) {
            addSong(currentSong)
        }
        for (index in visibleQueueIndices.sorted()) {
            addSong(playQueue.getOrNull(index))
        }
        for (index in from..to) {
            addSong(playQueue.getOrNull(index))
        }
        val desiredTargets = orderedSongs.map { song ->
            song to listOf<Any>(
                song.id, preferredMode, indicatorBackground,
                song.rawDateModified, context.isNightMode,
                song.data
            )
        }
        // Cancel jobs this batch supersedes (scrolled away,
        // queue changed) instead of letting them run ahead
        // of this batch in the semaphore queue.
        val desiredKeys = desiredTargets.map { it.second }.toSet()
        cancelStaleQueuePrecomputeJobs { it !in desiredKeys }
        for ((song, cacheKey) in desiredTargets) {
            launchQueuePrecompute(
                song, cacheKey, preferredMode, indicatorBackground,
                priority = cacheKey == highlightCacheKey
            )
        }
    }
    val reorderableListState = rememberReorderableLazyListState(listState) { from, to ->
        hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)

        val localQueue = reorderingQueue ?: return@rememberReorderableLazyListState
        if (from.index !in localQueue.indices ||
            to.index !in localQueue.indices
        ) {
            return@rememberReorderableLazyListState
        }
        reorderInfo = if (reorderInfo == null)
            Pair(from.index, to.index) else reorderInfo!!.first to to.index

        reorderingQueue = localQueue.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
    }

    ObserveAsEvent(playerViewModel.stopAfterPosition) { (title, canceled) ->
        if (title != null) {
            if (canceled) {
                context.showToast(context.getString(R.string.sleep_timer_stop_after_x_canceled, title))
            } else {
                context.showToast(context.getString(R.string.sleep_timer_stop_after_x, title))
            }
        }
    }

    fun toggleHapticFeedback(checked: Boolean) {
        if (checked) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ToggleOn)
        } else {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ToggleOff)
        }
    }

    LaunchedEffect(playQueue) {
        // Only drop the locally dragged order once the published
        // queue actually matches it. Clearing on any emission after
        // a fixed delay snapped the list back to the old order when
        // an unrelated emission (or the debounce itself) landed
        // before the move was published.
        val local = reorderingQueue
        if (local != null &&
            local.map { it.key } == playQueue.map { it.key }
        ) {
            reorderingQueue = null
            reorderInfo = null
        } else if (local != null) {
            // Safety net: if the move never publishes (rejected as
            // stale), do not keep the local order forever.
            delay((QUEUE_DEBOUNCE * 4).milliseconds)
            if (reorderingQueue === local) {
                reorderingQueue = null
                reorderInfo = null
            }
        }
    }

    LaunchedEffect(position, playQueue) {
        delay(QUEUE_DEBOUNCE.milliseconds)
        // Displayed-order index: the list shows the local drag
        // order, so the published index can point at a
        // different row while a drag (or its publish) is
        // still in flight.
        val target = latestDisplayedCurrentIndex
        if (target in playQueue.indices &&
            (shouldLocateCurrentTrackOnUpdate ||
                listState.firstVisibleItemIndex == position.previous)
        ) {
            // Far targets jump; animating across a large queue is
            // slow and janky. animateScrollToItem(-1) also crashed
            // when the queue emptied under an open queue screen.
            if (kotlin.math.abs(target - listState.firstVisibleItemIndex) > 20) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
            if (shouldLocateCurrentTrackOnUpdate) {
                shouldLocateCurrentTrackOnUpdate = false
            }
        }
    }

    LaunchedEffect(listState) {
        // Track the displayed current index too, so the locate
        // button follows the playing entry during a drag and
        // after a song change, not only on scroll.
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo to latestDisplayedCurrentIndex
        }.collect { (itemInfos, currentIndex) ->
            showLocateCurrentTrack = itemInfos.none { it.index == currentIndex }
        }
    }

    BottomSheetDialogSurface(
        title = {
            SmallHeader(
                title = currentSong.title,
                subtitle = currentSong.displayArtistName(),
                imageModel = currentSong,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalToggleButton(
                    checked = shuffleMode,
                    onCheckedChange = { checked ->
                        toggleHapticFeedback(checked)
                        shouldLocateCurrentTrackOnUpdate = true
                        playerViewModel.toggleShuffleMode()
                    },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shuffle_24dp),
                        contentDescription = stringResource(R.string.action_toggle_shuffle)
                    )
                }

                FilledTonalToggleButton(
                    checked = repeatMode != Player.REPEAT_MODE_OFF,
                    onCheckedChange = { checked ->
                        toggleHapticFeedback(checked)
                        playerViewModel.cycleRepeatMode()
                    },
                    shapes = ButtonGroupDefaults.connectedMiddleButtonShapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painter = when (repeatMode) {
                            Player.REPEAT_MODE_ALL -> painterResource(R.drawable.ic_repeat_24dp)
                            Player.REPEAT_MODE_ONE -> painterResource(R.drawable.ic_repeat_one_24dp)
                            else -> painterResource(R.drawable.ic_repeat_24dp)
                        },
                        contentDescription = stringResource(R.string.action_cycle_repeat)
                    )
                }

                FilledTonalToggleButton(
                    checked = queueLocked,
                    onCheckedChange = { checked ->
                        toggleHapticFeedback(checked)
                        // TODO migrate to DataStore Preferences
                        sharedPreferences.edit {
                            putBoolean(LOCKED_QUEUE, checked)
                        }
                    },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painter = if (queueLocked) {
                            painterResource(R.drawable.ic_lock_24dp)
                        } else {
                            painterResource(R.drawable.ic_lock_open_24dp)
                        },
                        contentDescription = stringResource(R.string.action_toggle_queue_lock)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(themeColors.surfaceContainerLowest.copy(alpha = .6f))
                    .padding(vertical = 12.dp)
                    .padding(start = 16.dp, end = 8.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_queue_music_24dp),
                    tint = themeColors.secondary,
                    contentDescription = null
                )

                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.up_next),
                        style = MaterialTheme.typography.titleMedium,
                        color = themeColors.secondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )

                    Text(
                        text = buildInfoString(
                            playQueue.songCountStr(context),
                            playQueue.songsDurationStr()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = themeColors.onSurfaceVariant
                    )
                }

                OverflowMenu(
                    items = listOf(
                        MenuItem.Button.DropDown(
                            icon = painterResource(R.drawable.ic_playlist_add_24dp),
                            text = stringResource(R.string.action_add_to_playlist),
                            onClick = { onAddToPlaylistClick(playQueue) }
                        ),
                        MenuItem.Button.DropDown(
                            icon = painterResource(R.drawable.ic_clear_all_24dp),
                            text = stringResource(R.string.clear_queue),
                            dangerous = true,
                            onClick = { playerViewModel.clearQueue() }
                        ),
                    ),
                    colors = MenuDefaults.dropDownMenuColors(themeColors.surfaceContainerHigh)
                )
            }
        },
        headingContentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
    ) {
        Box {
            LazyColumnScrollbar(
                state = listState,
                settings = ScrollbarSettings(
                    hideDelayMillis = 3000,
                    thumbMaxLength = 0.1f,
                    thumbSelectedColor = themeColors.primary,
                    thumbUnselectedColor = themeColors.primary
                )
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(8.dp) + PaddingValues(bottom = listBottomPadding),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = displayedQueue,
                        key = { _, item -> item.key }
                    ) { index, song ->
                        ReorderableItem(reorderableListState, key = song.key) {
                            // Identity, not published index: during a
                            // drag this row's displayed index moves
                            // with the entry, and displayedCurrentIndex
                            // is where the playing entry sits in that
                            // same displayed order, so highlight/EQ
                            // follow the song being dragged. Plain
                            // comparison, no remember: a remembered
                            // value keyed on position/index would not
                            // refresh when only the drag order changed.
                            val isCurrentSong = index == displayedCurrentIndex
                            val isActiveCurrentSong = isCurrentSong && indicatorActive
                            // Tap/menu actions run against the
                            // published queue, so translate this
                            // row back to its published index by
                            // entry key at click time (not during
                            // composition). -1 = entry no longer in
                            // the published queue; the action is
                            // skipped instead of hitting whichever
                            // song now sits at the displayed index.
                            val publishedIndexOfThisSong = {
                                playQueue.indexOfFirst { it.key == song.key }
                            }

                            val alpha by animateFloatAsState(
                                targetValue = if (isCurrentSong || index >= displayedCurrentIndex) 1f else .5f
                            )
                            val color by animateColorAsState(
                                targetValue = if (isActiveCurrentSong) {
                                    themeColors.primaryContainer
                                } else {
                                    themeColors.surfaceContainer
                                },
                                animationSpec = tween(400)
                            )
                            val contentColor by animateColorAsState(
                                targetValue = if (isActiveCurrentSong) {
                                    themeColors.onPrimaryContainer
                                } else {
                                    themeColors.onSurfaceVariant
                                },
                                animationSpec = tween(400)
                            )
                            val cornerRadius by animateDpAsState(
                                targetValue = if (isPlaying && isActiveCurrentSong) 50.dp else 12.dp,
                                animationSpec = tween(400)
                            )
                            val nowPlayingDescription = when (indicatorState) {
                                PlayingIndicatorState.PLAYING ->
                                    stringResource(R.string.now_playing)
                                PlayingIndicatorState.BUFFERING -> "Buffering"
                                else -> "Paused"
                            }
                            Surface(
                                modifier = if (isActiveCurrentSong) {
                                    Modifier.semantics {
                                        stateDescription = nowPlayingDescription
                                    }
                                } else {
                                    Modifier
                                },
                                onClick = {
                                    if (isCurrentSong) {
                                        playerViewModel.togglePlayPause()
                                    } else {
                                        val publishedIndex = publishedIndexOfThisSong()
                                        if (publishedIndex >= 0) {
                                            playerViewModel.playSongAt(publishedIndex)
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(cornerRadius),
                                color = color.copy(alpha),
                                contentColor = contentColor.copy(alpha)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    // Queue own code: the cover
                                    // always stays visible, playing
                                    // or not — no EQ over/replacing
                                    // it. The playing indicator is
                                    // the title color + the EQ bars
                                    // beside the drag handle below.
                                    MediaImage(
                                        model = song,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )

                                    Spacer(Modifier.width(16.dp))

                                    Column(
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = song.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (isActiveCurrentSong &&
                                                highlightColor != null
                                            ) {
                                                Color(highlightColor)
                                            } else {
                                                contentColor
                                            },
                                            overflow = TextOverflow.Ellipsis,
                                            maxLines = 1
                                        )

                                        Text(
                                            text = song.songInfo(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = contentColor.copy(alpha = 0.8f),
                                            overflow = TextOverflow.Ellipsis,
                                            maxLines = 1
                                        )
                                    }

                                    // Queue own code: the EQ slot is
                                    // always reserved at a fixed
                                    // size, so the title width does
                                    // not shift when the EQ appears
                                    // or disappears on song change.
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier.size(
                                            width = 18.dp, height = 16.dp
                                        ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isActiveCurrentSong) {
                                            QueueEqBars(
                                                color = highlightColor?.let { Color(it) }
                                                    ?: contentColor,
                                                // Queue own code: only
                                                // actually-playing
                                                // animates; paused,
                                                // buffering and the
                                                // song-change transition
                                                // settle to all-small
                                                // bars and then stop
                                                // redrawing, and grow
                                                // smoothly on play.
                                                isPlaying = indicatorState ==
                                                    PlayingIndicatorState.PLAYING,
                                                modifier = Modifier.size(
                                                    width = 18.dp, height = 16.dp
                                                )
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    if (!queueLocked) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_drag_handle_24dp),
                                            contentDescription = stringResource(R.string.reorder_action),
                                            modifier = Modifier.draggableHandle(
                                                onDragStarted = {
                                                    hapticFeedback.performHapticFeedback(
                                                        HapticFeedbackType.GestureThresholdActivate
                                                    )
                                                    reorderInfo = null
                                                    reorderingQueue = playQueue
                                                },
                                                onDragStopped = {
                                                    hapticFeedback.performHapticFeedback(
                                                        HapticFeedbackType.GestureEnd
                                                    )
                                                    reorderInfo?.let { (from, to) ->
                                                        playerViewModel.moveSong(from, to)
                                                    }
                                                }
                                            )
                                        )
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    QueueItemMenu(
                                        // Enabled state in displayed
                                        // coordinates (what the user
                                        // sees); the actions below
                                        // translate back to the
                                        // published index by entry key.
                                        itemIndex = index,
                                        queueIndex = displayedCurrentIndex,
                                        onStopAfterThisTrackClick = {
                                            val publishedIndex = publishedIndexOfThisSong()
                                            if (publishedIndex >= 0) {
                                                playerViewModel.stopAt(publishedIndex)
                                            }
                                        },
                                        onPutAfterCurrentTrackClick = {
                                            val publishedIndex = publishedIndexOfThisSong()
                                            if (publishedIndex >= 0) {
                                                playerViewModel.moveToNextPosition(publishedIndex)
                                            }
                                        },
                                        onRemoveFromQueueClick = {
                                            val publishedIndex = publishedIndexOfThisSong()
                                            if (publishedIndex >= 0) {
                                                playerViewModel.removePosition(publishedIndex)
                                            }
                                        },
                                        onAddToPlaylistClick = {
                                            onAddToPlaylistClick(listOf(song))
                                        },
                                        onShareClick = {
                                            onShareClick(song)
                                        },
                                        onDeleteFromDeviceClick = {
                                            onDeleteSongClick(song)
                                        },
                                        onDetailsClick = {
                                            onDetailsClick(song)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showLocateCurrentTrack,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .padding(bottom = 16.dp)
                    .align(Alignment.BottomCenter)
            ) {
                Button(
                    onClick = {
                        // Displayed-order index, matching the
                        // rows actually on screen during a drag.
                        val target = displayedCurrentIndex
                        if (target in displayedQueue.indices) {
                            coroutineScope.launch {
                                if (kotlin.math.abs(
                                        target - listState.firstVisibleItemIndex
                                    ) > 20
                                ) {
                                    listState.scrollToItem(target)
                                } else {
                                    listState.animateScrollToItem(target)
                                }
                            }
                        }
                    },
                    contentPadding = ButtonDefaults.MediumContentPadding
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_recenter_24dp),
                        contentDescription = null
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.go_to_current_track))
                }
            }
        }
    }
}

@Composable
private fun QueueItemMenu(
    itemIndex: Int,
    queueIndex: Int,
    onStopAfterThisTrackClick: () -> Unit,
    onPutAfterCurrentTrackClick: () -> Unit,
    onRemoveFromQueueClick: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    onShareClick: () -> Unit,
    onDeleteFromDeviceClick: () -> Unit,
    onDetailsClick: () -> Unit
) {
    OverflowMenu(
        items = listOf(
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_stop_circle_24dp),
                text = stringResource(R.string.sleep_timer_stop_after_this_track),
                enabled = itemIndex >= queueIndex,
                onClick = onStopAfterThisTrackClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_queue_play_next_24dp),
                text = stringResource(R.string.put_after_current_track),
                enabled = itemIndex > (queueIndex + 1),
                onClick = onPutAfterCurrentTrackClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_remove_from_queue_24dp),
                text = stringResource(R.string.action_remove_from_playing_queue),
                onClick = onRemoveFromQueueClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_playlist_add_24dp),
                text = stringResource(R.string.action_add_to_playlist),
                onClick = onAddToPlaylistClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_share_24dp),
                text = stringResource(R.string.action_share),
                onClick = onShareClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_delete_24dp),
                text = stringResource(R.string.action_delete_from_device),
                onClick = onDeleteFromDeviceClick
            ),
            MenuItem.Button.DropDown(
                icon = painterResource(R.drawable.ic_info_24dp),
                text = stringResource(R.string.action_details),
                onClick = onDetailsClick
            )
        ),
        colors = MenuDefaults.dropDownMenuColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )
}

/**
 * The same highlight color the generated scheme resolves to,
 * computed directly from the cover so it is ready before the
 * song is played: Vibrant uses the palette primary text color,
 * Material You uses the Monet primary seeded by the palette
 * vibrant color. A cover that fails to load uses the error
 * palette, matching the scheme for a song without art. Kept
 * separate in this file, like each list adapter keeps its own.
 */
private suspend fun computeQueueHighlightColor(
    context: android.content.Context,
    song: Song,
    mode: PlayerColorScheme.Mode,
    background: Int
): Int? {
    val result = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context)
            .data(song)
            .size(256)
            .build()
    )
    val palette = if (result is SuccessResult) {
        val bitmap = result.image.toBitmap()
        if (bitmap.isRecycled) return null
        PaletteProcessor.getPaletteColor(context, bitmap)
    } else {
        PaletteColor.errorColor(context)
    }
    // Generate the exact scheme the player would generate for
    // this palette and resolve through the same path, so the
    // precomputed color is identical to the scheme color that
    // replaces it (no subtle shift on scheme arrival).
    val scheme = PlayerColorScheme.autoColorScheme(context, palette, mode)
        .copy(songId = song.id)
    return resolveQueueHighlightColor(scheme, song.id, mode, background)
}

// Queue title/EQ color helpers. Kept separate in this file,
// like each list adapter / Mini Player / Home keeps its own:
// the shared controller that briefly replaced the Songs logic
// broke the Songs indicator while Search and Queue kept
// working. The mode is a parameter, never re-read from
// preferences here: a precompute started in a theme mode must
// not resolve (and cache) blue under its theme-mode key if
// the user switches modes while it runs.

// Blue (#55B7FE), same as the song lists: exact final color
// in other modes / unusable scheme, never the pending
// interim in Material You/Vibrant/Enhanced.
private const val QUEUE_FALLBACK_BLUE = 0xFF55B7FE.toInt()
// Cap on queued+running Queue precompute jobs (the
// semaphore separately caps concurrency at 3). Sized to
// cover the visible rows plus neighbours; the current
// song launches with priority and is never blocked by
// it, so the cap only drops the lowest-priority tail.
private const val QUEUE_PRECOMPUTE_MAX_JOBS = 32

// What one Queue precompute job computes, kept so a
// queued job can be relaunched (priority promotion) or a
// cap-dropped one refilled without recomputing its
// inputs. Queue's own copy, like the rest of its
// indicator code.
private data class QueuePrecomputeTarget(
    val song: Song,
    val mode: PlayerColorScheme.Mode,
    val background: Int
)

/**
 * Highlight color follows the player color mode: Material
 * You (and Enhanced) uses the Material You primary color,
 * Vibrant (and Enhanced) uses the player title color, every
 * other mode uses exact blue. Null means this song's scheme
 * is not ready yet: the caller shows the cached color or
 * the default content color until it arrives, never the
 * previous song's color.
 */

// Queue own LRU cache access: a color that is actually used,
// or newly stored, becomes most-recent; eviction removes
// least-recently-used entries only, never the just-stored
// entry, and always enforces the 128 cap. Main thread only
// (composition, effects, job completions), like the rest of
// Queue's indicator bookkeeping.
private fun queueHighlightColorFromCache(
    cache: MutableMap<List<Any>, Int>,
    cacheKey: List<Any>
): Int? {
    val color = cache.remove(cacheKey) ?: return null
    cache[cacheKey] = color
    return color
}

private fun storeQueueHighlightColor(
    cache: MutableMap<List<Any>, Int>,
    cacheKey: List<Any>,
    color: Int,
    protectedSongId: Long
) {
    cache.remove(cacheKey)
    cache[cacheKey] = color
    while (cache.size > 128) {
        val eldest = cache.keys.firstOrNull {
            it != cacheKey && it.firstOrNull() != protectedSongId
        } ?: cache.keys.firstOrNull {
            it != cacheKey
        } ?: break
        cache.remove(eldest)
    }
}

private fun resolveQueueHighlightColor(
    scheme: PlayerColorScheme,
    songId: Long,
    preferredMode: PlayerColorScheme.Mode,
    background: Int
): Int? {
    val raw = when (preferredMode) {
        PlayerColorScheme.Mode.MaterialYou,
        PlayerColorScheme.Mode.MaterialYouEnhanced -> scheme.primaryColor
        PlayerColorScheme.Mode.VibrantColor,
        PlayerColorScheme.Mode.VibrantColorEnhanced -> scheme.onSurfaceColor
        else -> return QUEUE_FALLBACK_BLUE
    }
    if (scheme.mode != preferredMode || scheme.songId != songId) return null
    val usable = raw != 0 && android.graphics.Color.alpha(raw) != 0
    // Exact blue, matching the other blue paths; only real
    // scheme colors go through contrast adjustment.
    if (!usable) return QUEUE_FALLBACK_BLUE
    return adjustQueueHighlightContrast(raw, background)
}

private fun adjustQueueHighlightContrast(raw: Int, background: Int): Int {
    // Title text is normal-size, so 3.0 (large text / graphics)
    // still read weak: adjust to 4.5 against the actual row
    // background. Already-readable colors return untouched, so
    // the player title color itself is kept whenever it reads
    // well here. A translucent scheme color would blend into
    // the background and lose contrast, so it is made opaque
    // first (scheme colors are opaque in practice).
    val opaque = ColorUtils.setAlphaComponent(raw, 255)
    if (ColorUtils.calculateContrast(opaque, background) >= 4.5) {
        return opaque
    }
    // Move lightness in whichever direction has more headroom
    // against this background (the old luminance > 0.5 split
    // picked the weaker direction on mid-tone backgrounds and
    // could never reach the target there). Black or white
    // always reaches at least ~4.58 against any background,
    // so 4.5 is always reachable. Hue and saturation are
    // kept, so the color stays recognizably the cover color,
    // only darker on light backgrounds / lighter on dark ones.
    val darken = ColorUtils.calculateContrast(android.graphics.Color.BLACK, background) >=
        ColorUtils.calculateContrast(android.graphics.Color.WHITE, background)
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(opaque, hsl)
    var adjusted = opaque
    var steps = 0
    while (ColorUtils.calculateContrast(adjusted, background) < 4.5 &&
        steps < 50
    ) {
        hsl[2] = if (darken) {
            (hsl[2] - 0.02f).coerceAtLeast(0f)
        } else {
            (hsl[2] + 0.02f).coerceAtMost(1f)
        }
        adjusted = ColorUtils.HSLToColor(hsl)
        steps++
        if (hsl[2] == 0f || hsl[2] == 1f) break
    }
    return adjusted
}

/**
 * Queue's own EQ bars (#31), kept in this screen instead of
 * the shared animated component: that component's infinite
 * transition kept redrawing the Canvas every frame even
 * while paused/buffering, when the bars are meant to sit
 * still as all-small bars. Here the phase only runs while
 * actually playing, plus the short settle to small bars on
 * pause; once settled nothing animates or redraws until
 * playback resumes. A row scrolled off screen leaves the
 * composition, which cancels the effect. Scrolling with
 * the row visible does not pause the bars.
 */
@Composable
private fun QueueEqBars(
    color: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val barWidthPx = with(density) { 3.dp.toPx() }
    val gapPx = with(density) { 2.dp.toPx() }
    val phase = remember { Animatable(0f) }
    // 0 = all bars small, 1 = full animation height. A row
    // first composed while playing starts full, as before;
    // toggling play/pause ramps it, so bars settle to small
    // instead of freezing mid-height and grow back on play.
    val activity = remember {
        Animatable(if (isPlaying) 1f else 0f)
    }
    var phaseDirection by remember { mutableIntStateOf(1) }

    LaunchedEffect(isPlaying) {
        // Same back-and-forth phase as before (0..2pi over
        // 1800ms, reversing), but driven only while needed:
        // while playing, and while the bars settle on pause.
        suspend fun runQueueEqPhase() {
            while (true) {
                val target = if (phaseDirection > 0) {
                    (2f * Math.PI).toFloat()
                } else {
                    0f
                }
                val distance = abs(target - phase.value)
                if (distance < 0.001f) {
                    phaseDirection = -phaseDirection
                    continue
                }
                val duration = (1800f * distance /
                    (2f * Math.PI).toFloat()).toInt().coerceAtLeast(1)
                phase.animateTo(
                    target,
                    tween(duration, easing = LinearEasing)
                )
                phaseDirection = -phaseDirection
            }
        }
        if (isPlaying) {
            coroutineScope {
                launch {
                    activity.animateTo(
                        1f,
                        tween(220, easing = FastOutSlowInEasing)
                    )
                }
                runQueueEqPhase()
            }
        } else {
            coroutineScope {
                val phaseJob = launch { runQueueEqPhase() }
                activity.animateTo(
                    0f,
                    tween(220, easing = FastOutSlowInEasing)
                )
                // Settled at small bars: stop the phase so
                // the Canvas is not redrawn every frame
                // while paused/buffering.
                phaseJob.cancel()
            }
        }
    }

    Canvas(modifier = modifier) {
        val t = phase.value
        val activityValue = activity.value
        val barCount = 4
        val totalWidth = barCount * barWidthPx +
            (barCount - 1) * gapPx
        var x = (size.width - totalWidth) / 2f
        repeat(barCount) { i ->
            val barPhase = t * (1f + i * 0.35f) + i * 0.8f
            val wave = (sin(barPhase) + 1f) * 0.5f
            val shaped = wave * wave
            // activity 0 -> every bar exactly 0.20 of the
            // height (all small, never zero), as before.
            val fraction = 0.10f + 0.85f * shaped * activityValue +
                0.10f * (1f - activityValue)
            val barHeight = size.height * fraction
            val y = (size.height - barHeight) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidthPx, barHeight),
                cornerRadius = CornerRadius(barWidthPx / 2f)
            )
            x += barWidthPx + gapPx
        }
    }
}
