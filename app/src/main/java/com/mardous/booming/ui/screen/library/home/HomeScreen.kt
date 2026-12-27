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

package com.mardous.booming.ui.screen.library.home

import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.preference.PreferenceManager
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.mardous.booming.R
import com.mardous.booming.core.MediaEventBus
import com.mardous.booming.core.model.LibraryMargin
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.model.player.PlayerColorScheme
import com.mardous.booming.core.palette.PaletteProcessor
import com.mardous.booming.data.model.Album
import com.mardous.booming.data.model.ContentType
import com.mardous.booming.data.model.Song
import com.mardous.booming.data.model.Suggestion
import com.mardous.booming.extensions.isNightMode
import com.mardous.booming.extensions.observeKeyAsState
import com.mardous.booming.ui.component.compose.BoomingMusicTopAppBar
import com.mardous.booming.ui.component.compose.EmptyView
import com.mardous.booming.ui.component.compose.menu.MenuDefaults
import com.mardous.booming.ui.component.compose.menu.MenuItem
import com.mardous.booming.ui.component.compose.menu.TopAppBarMenu
import com.mardous.booming.ui.component.compose.rememberTopAppBarScrollBehavior
import com.mardous.booming.ui.component.views.TopAppBarLayout
import com.mardous.booming.ui.screen.library.LibraryViewModel
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.util.APPBAR_MODE
import com.mardous.booming.util.AppBarMode
import com.mardous.booming.util.NOW_PLAYING_SCREEN
import com.mardous.booming.util.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinActivityViewModel
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

sealed class HomeUiState {
    data object Loading : HomeUiState()
    data object Empty : HomeUiState()
    data class Success(val suggestions: List<Suggestion>) : HomeUiState()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onActionClick: (ContentType) -> Unit,
    onShuffleClick: () -> Unit,
    onSongItemClick: (List<Song>, Int) -> Unit,
    onItemClick: (Any) -> Unit,
    onPlayAlbumClick: (Album) -> Unit,
    onOpenSuggestion: (Suggestion) -> Unit,
    onSearchClick: () -> Unit,
    onSettingsClick: () -> Unit,
    scrollToTopTrigger: Boolean = false,
    onScrollToTopDone: () -> Unit = {},
    homeViewModel: HomeViewModel = koinViewModel(),
    libraryViewModel: LibraryViewModel = koinActivityViewModel(),
    playerViewModel: PlayerViewModel = koinActivityViewModel()
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val miniPlayerMargin by libraryViewModel.getMiniPlayerMargin().observeAsState(LibraryMargin(0))

    val listState = rememberLazyListState()
    val bottomContentPadding by remember {
        derivedStateOf { with(density) { miniPlayerMargin.totalMargin.toDp() } + 16.dp }
    }

    val preferences = remember { PreferenceManager.getDefaultSharedPreferences(context) }
    val headerMode by preferences.observeKeyAsState(APPBAR_MODE, TopAppBarLayout.AppBarMode.SIMPLE) {
        if (preferences.getString(it, null) == AppBarMode.COMPACT) {
            TopAppBarLayout.AppBarMode.SIMPLE
        } else TopAppBarLayout.AppBarMode.COLLAPSING
    }

    // Home title color, this screen's own code (separate from
    // the song lists / Search / Files / Queue / Mini Player on
    // purpose, so a change here cannot break their indicator
    // and vice versa). Same rule as the lists: Material You
    // (and Enhanced) uses the Material You primary color,
    // Vibrant (and Enhanced) uses the player title color,
    // every other mode uses blue. It paints the current
    // song's title in the Home song rows (Rediscover, and
    // For you in landscape) and the current album's name in
    // Listen now; paused keeps the color, like the lists.
    val currentSong by playerViewModel.currentSongFlow.collectAsStateWithLifecycle()
    val colorScheme by playerViewModel.colorSchemeFlow.collectAsStateWithLifecycle()
    // Re-read the preferred mode when the now-playing style
    // or its color mode changes in Settings, instead of
    // keeping the old mode's title color until the next song
    // change. Preferred mode comes from preferences, not the
    // published scheme: right after a mode switch the scheme
    // still carries the old mode and trusting it would flash
    // the old mode's color.
    val nowPlayingStyle = Preferences.nowPlayingScreen
    // Own listener that never reads the stored value:
    // observeKeyAsState would raw-getString these keys, which
    // Preferences deliberately guards against wrong-typed
    // values from hand-edited backups.
    var preferenceChangeVersion by remember { mutableStateOf(0) }
    DisposableEffect(preferences, nowPlayingStyle) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
            if (key == NOW_PLAYING_SCREEN ||
                key == Preferences.getNowPlayingColorSchemeKey(nowPlayingStyle)
            ) {
                preferenceChangeVersion++
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val preferredMode = remember(preferenceChangeVersion, nowPlayingStyle) {
        Preferences.getNowPlayingColorSchemeMode(nowPlayingStyle)
    }
    // Song-row titles sit on a surfaceContainerLow card, so
    // they adjust against that exact card color (the same
    // tone the lists/Mini Player check against). Album names
    // sit on the cover's black gradient, so they adjust
    // against the gradient's worst case instead: the
    // card-adjusted color is darkened in light mode and
    // would be unreadable there.
    val cardBackground = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    // Album gradient at the title's position (the gradient
    // only reaches 80% black at the card's bottom edge, the
    // title sits above it) over a white cover: adjusting
    // against pure black left the title weak over bright
    // covers.
    val albumBackground = 0xFF666666.toInt()
    // Retained outside the composition (see the store at
    // the bottom of this file): leaving and returning to
    // Home, or rotating, used to drop every precomputed
    // color and recompute the whole batch. Only colors and
    // their keys are retained, never a Context or Song, and
    // the cache stays capped by storeHomeHighlightColor.
    val highlightColorCache = HomeHighlightColorStore.cache
    // Bumped when a precomputed color lands in the cache above
    // (a plain map write does not recompose), so a title
    // showing the pending default color repaints with the
    // real color right away.
    var highlightCacheVersion by remember { mutableStateOf(0) }
    // Cover edits (tag editor) arrive as a history list on
    // the bus; the collector below evicts only the affected
    // entries from the retained cache. This is the scheme
    // instance that was current when an edit hit the
    // current song/album: it was generated from the old
    // cover, so while it is still the published scheme
    // (identity check) its color must not repaint the
    // title or be re-stored into the evicted cache — the
    // pending default / recomputed color shows instead
    // until a fresh scheme instance arrives.
    val mediaEventBus: MediaEventBus = koinInject()
    var staleScheme by remember {
        mutableStateOf<PlayerColorScheme?>(null)
    }
    // In-flight precompute jobs by cache key, so stale
    // ones (old mode, superseded suggestions) can be
    // cancelled instead of queueing ahead of the colors
    // about to be shown. Composition-scoped like before:
    // leaving Home cancels the jobs, only the color cache
    // above is retained.
    val precomputeJobs = remember {
        mutableMapOf<HomeHighlightCacheKey, Job>()
    }
    // Bookkeeping for priority promotion and cap refill
    // (this screen's own copy): the song each job
    // computes for, its launch order, whether it holds a
    // semaphore permit already, and whether it launched
    // with priority. The backlog holds cap-dropped
    // targets in launch order so a finishing job can
    // refill the freed slot instead of the tail waiting
    // for the next suggestions/mode change. Plain
    // remembered maps, written from effects and job
    // completions on the main thread, never read during
    // composition.
    val precomputeTargets = remember {
        mutableMapOf<HomeHighlightCacheKey, Song>()
    }
    val precomputeSequences = remember {
        mutableMapOf<HomeHighlightCacheKey, Long>()
    }
    val runningPrecomputeJobs = remember {
        mutableMapOf<HomeHighlightCacheKey, Job>()
    }
    val priorityPrecomputeKeys = remember {
        mutableSetOf<HomeHighlightCacheKey>()
    }
    val precomputeBacklog = remember {
        mutableMapOf<HomeHighlightCacheKey, Song>()
    }
    val nextPrecomputeSequence = remember { mutableStateOf(0L) }
    val refillingPrecomputeBacklog = remember {
        mutableStateOf(false)
    }
    // Palette extraction is CPU work; cap it so Home does not
    // flood Dispatchers.Default on open.
    val precomputeSemaphore = remember { Semaphore(3) }
    val coroutineScope = rememberCoroutineScope()
    val isLandscape = LocalConfiguration.current.orientation ==
        Configuration.ORIENTATION_LANDSCAPE
    val isNightMode = context.isNightMode
    val songCacheKey = HomeHighlightCacheKey(
        id = currentSong.id,
        isAlbum = false,
        mode = preferredMode,
        background = cardBackground,
        rawDateModified = currentSong.rawDateModified,
        isNightMode = isNightMode,
        // MediaStore ids can collide across volumes; the
        // file path keeps another volume's same-id song
        // from hitting this color.
        identity = currentSong.data
    )
    // Keyed by album, not song: any track of the album keeps
    // the album name colored, and the precomputed color comes
    // from the album's first track (the one the play button
    // starts), whose cover is the album cover. No
    // rawDateModified here, or later tracks would never hit
    // the precomputed entry.
    val albumCacheKey = HomeHighlightCacheKey(
        id = currentSong.albumId,
        isAlbum = true,
        mode = preferredMode,
        background = albumBackground,
        rawDateModified = 0L,
        isNightMode = isNightMode,
        // Album identity is the volume the computing
        // track lives on (same album id, other volume =
        // different album).
        identity = currentSong.volumeName.orEmpty()
    )
    val hasCurrentSong = currentSong.id != -1L
    // Latest current keys, for precompute jobs that finish
    // after the song/mode has already moved on.
    val latestSongCacheKey by rememberUpdatedState(songCacheKey)
    val latestAlbumCacheKey by rememberUpdatedState(albumCacheKey)
    // Latest values for the cover-edit collector below,
    // which runs for the whole composition and must act
    // on the song/mode/background current when an edit
    // lands, not the ones captured at first composition.
    val latestCurrentSong by rememberUpdatedState(currentSong)
    val latestColorScheme by rememberUpdatedState(colorScheme)
    val latestPreferredMode by rememberUpdatedState(preferredMode)
    val latestCardBackground by rememberUpdatedState(cardBackground)
    val latestIsLandscape by rememberUpdatedState(isLandscape)
    val latestIsNightMode by rememberUpdatedState(isNightMode)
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
    val resolvedSongColor = if (hasCurrentSong && !schemeIsStale) {
        resolveHomeHighlightColor(
            colorScheme, currentSong.id, preferredMode, cardBackground
        )
    } else {
        null
    }
    val resolvedAlbumColor = if (hasCurrentSong && !schemeIsStale) {
        resolveHomeHighlightColor(
            colorScheme, currentSong.id, preferredMode, albumBackground
        )
    } else {
        null
    }
    LaunchedEffect(
        songCacheKey, albumCacheKey, resolvedSongColor, resolvedAlbumColor
    ) {
        if (colorScheme.mode == preferredMode &&
            colorScheme.songId == currentSong.id
        ) {
            val protectedKeys = setOf(songCacheKey, albumCacheKey)
            resolvedSongColor?.let {
                storeHomeHighlightColor(
                    highlightColorCache, songCacheKey, it, protectedKeys
                )
            }
            resolvedAlbumColor?.let {
                storeHomeHighlightColor(
                    highlightColorCache, albumCacheKey, it, protectedKeys
                )
            }
        }
    }
    // Null = pending: in Material You / Vibrant (and Enhanced)
    // modes, while the new song's scheme is still being
    // generated and no cached/precomputed color is ready, the
    // title keeps its default color instead of painting blue
    // and then jumping to the real color — the blue blink.
    // Blue is only the final color in the other modes
    // (resolve returns it directly), where it needs no
    // preload and cannot blink. Never the previous song's
    // color (the overlap). The real color replaces the
    // default as soon as the scheme for this song arrives.
    val songTitleColor = if (hasCurrentSong) {
        // Read the version so precompute completion recomposes.
        highlightCacheVersion
        resolvedSongColor
            ?: homeHighlightColorFromCache(
                highlightColorCache, songCacheKey
            )
    } else {
        null
    }
    val albumTitleColor = if (hasCurrentSong) {
        highlightCacheVersion
        resolvedAlbumColor
            ?: homeHighlightColorFromCache(
                highlightColorCache, albumCacheKey
            )
    } else {
        null
    }
    // Cancel precompute jobs that are no longer wanted
    // (old mode, superseded suggestions): left running,
    // they hold semaphore permits and queue ahead of the
    // current song/album color. This screen's own copy,
    // like the rest of its indicator code.
    fun cancelStaleHomePrecomputeJobs(
        isStale: (HomeHighlightCacheKey) -> Boolean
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
        // refilling one after a mode/suggestions change
        // would compute a color nobody is about to show.
        precomputeBacklog.keys.filter(isStale).forEach {
            precomputeBacklog.remove(it)
        }
    }
    // One precompute job: deduped by cache key, capped by
    // the semaphore, best-effort. Completion only recomposes
    // Home when the landed color is the one currently on
    // screen; other items read the cache when they become
    // current (the song flow recomposes then), so bumping
    // for every item would recompose all of Home dozens of
    // times during the first precompute batch.
    fun launchHomePrecompute(
        song: Song,
        cacheKey: HomeHighlightCacheKey,
        priority: Boolean = false
    ) {
        if (song.id == -1L) {
            return
        }
        if (cacheKey in highlightColorCache) {
            precomputeBacklog.remove(cacheKey)
            return
        }
        if (cacheKey in precomputeJobs) {
            // Already queued from an earlier batch:
            // dedupe alone would keep its old FIFO
            // position in the semaphore queue, behind
            // every waiter launched before it. A priority
            // request (current song/album) promotes it
            // instead: cancel every still-queued
            // non-priority waiter (ahead of it and behind
            // it, or the relaunched job would queue behind
            // the ones that were behind), relaunch it
            // first, then relaunch the displaced waiters
            // in their original order. Jobs already
            // holding a permit, and the other priority job
            // (song vs album), are never touched. After
            // promotion it is the earliest queued
            // non-priority waiter, so repeat batches do
            // not promote (and churn) again.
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
            launchHomePrecompute(song, cacheKey, priority = true)
            for ((displacedKey, displacedSong) in displaced) {
                launchHomePrecompute(displacedSong, displacedKey)
            }
            for ((key, backlogSong) in olderBacklog) {
                if (key !in precomputeBacklog) {
                    precomputeBacklog[key] = backlogSong
                }
            }
            return
        }
        // Bound the queue, not just the concurrency: the
        // semaphore caps running jobs, but a whole Home
        // batch (dozens of items) could queue as waiters
        // behind it, and a superseded batch queued ahead
        // of the next one. The current song/album launch
        // with priority so the cap can never block the
        // color that is on screen; stale cancellation in
        // the effects below keeps the total bounded.
        // Dropped targets wait in the backlog and refill
        // as jobs finish, instead of needing the next
        // suggestions/mode change.
        if (!priority &&
            precomputeJobs.size >= HOME_PRECOMPUTE_MAX_JOBS
        ) {
            if (cacheKey !in precomputeBacklog) {
                precomputeBacklog[cacheKey] = song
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
                        computeHomeHighlightColor(
                            context, song,
                            cacheKey.mode, cacheKey.background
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
                // (stale mode/suggestions, or Home left): do
                // not cache or repaint from a superseded job.
                ensureActive()
                if (color != null) {
                    storeHomeHighlightColor(
                        highlightColorCache, cacheKey, color,
                        protectedKeys = setOf(
                            latestSongCacheKey, latestAlbumCacheKey
                        )
                    )
                    if (cacheKey == latestSongCacheKey ||
                        cacheKey == latestAlbumCacheKey
                    ) {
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
        precomputeTargets[cacheKey] = song
        precomputeSequences[cacheKey] = nextPrecomputeSequence.value++
        if (priority) {
            priorityPrecomputeKeys.add(cacheKey)
        }
        job.invokeOnCompletion {
            // Identity-checked: a cancelled old job must not
            // drop a newer job's dedupe entry. Then refill
            // the freed cap slot from the backlog: launch
            // the oldest cap-dropped targets that are
            // still wanted (stale ones were pruned by the
            // batch/mode change that superseded them),
            // instead of the tail waiting for the next
            // suggestions/mode change. Only cap-dropped
            // targets ever enter the backlog, so a color
            // that computed to null or failed is not
            // retried here and refill cannot loop.
            if (precomputeJobs[cacheKey] === job) {
                precomputeJobs.remove(cacheKey)
                precomputeTargets.remove(cacheKey)
                precomputeSequences.remove(cacheKey)
                priorityPrecomputeKeys.remove(cacheKey)
            }
            if (!refillingPrecomputeBacklog.value &&
                coroutineScope.isActive
            ) {
                refillingPrecomputeBacklog.value = true
                try {
                    while (precomputeJobs.size <
                        HOME_PRECOMPUTE_MAX_JOBS &&
                        precomputeBacklog.isNotEmpty()
                    ) {
                        val (backlogKey, backlogSong) =
                            precomputeBacklog.entries.first()
                        precomputeBacklog.remove(backlogKey)
                        if (backlogKey in highlightColorCache ||
                            backlogKey in precomputeJobs
                        ) {
                            continue
                        }
                        launchHomePrecompute(
                            backlogSong, backlogKey
                        )
                    }
                } finally {
                    refillingPrecomputeBacklog.value = false
                }
            }
        }
        job.start()
    }
    // Mode switch (or first composition) with a song already
    // current: precompute its Home colors in the new mode,
    // like Mini Player does, instead of showing the
    // pending default until the regenerated scheme
    // arrives. Keyed by
    // mode/background only, not by song: per-song-change
    // precompute would run even while Home is not the
    // visible tab, and Home items are already precomputed
    // below.
    LaunchedEffect(preferredMode, cardBackground, isNightMode) {
        if (preferredMode != PlayerColorScheme.Mode.MaterialYou &&
            preferredMode != PlayerColorScheme.Mode.MaterialYouEnhanced &&
            preferredMode != PlayerColorScheme.Mode.VibrantColor &&
            preferredMode != PlayerColorScheme.Mode.VibrantColorEnhanced
        ) {
            // Blue modes need no precompute: drop any
            // theme-mode jobs still queued from before.
            cancelStaleHomePrecomputeJobs { true }
            return@LaunchedEffect
        }
        // Mode/background/night switch: cancel the old
        // jobs right away, before launching the current
        // song/album below, so the new mode's on-screen
        // color is not stuck behind the stale queue. Album
        // colors adjust against a constant, so only song-row
        // jobs go stale on a card-background change.
        cancelStaleHomePrecomputeJobs { key ->
            key.mode != preferredMode ||
                key.isNightMode != isNightMode ||
                (!key.isAlbum && key.background != cardBackground)
        }
        if (hasCurrentSong) {
            launchHomePrecompute(currentSong, songCacheKey, priority = true)
            if (currentSong.albumId != -1L) {
                launchHomePrecompute(currentSong, albumCacheKey, priority = true)
            }
        }
    }
    // Precompute the real title color for the Home items
    // that can show one (Listen now albums, Rediscover
    // songs, For you songs in landscape) before any of them
    // is tapped. Without this, a first-time song paints
    // the default color while its scheme generates and
    // then jumps to the real color. Separate code in this
    // screen on purpose, same
    // as each list adapter keeps its own.
    val suggestions = (uiState as? HomeUiState.Success)?.suggestions.orEmpty()
    LaunchedEffect(
        suggestions, preferredMode, cardBackground, isLandscape, isNightMode
    ) {
        // Other modes paint exact blue as their final color,
        // so there is nothing to precompute for them.
        if (preferredMode != PlayerColorScheme.Mode.MaterialYou &&
            preferredMode != PlayerColorScheme.Mode.MaterialYouEnhanced &&
            preferredMode != PlayerColorScheme.Mode.VibrantColor &&
            preferredMode != PlayerColorScheme.Mode.VibrantColorEnhanced
        ) {
            cancelStaleHomePrecomputeJobs { true }
            return@LaunchedEffect
        }
        if (suggestions.isEmpty()) {
            // Transient empty (a loading refresh between
            // two real batches): do not cancel the
            // in-flight batch or prune its backlog, or
            // every refresh would throw away queued work
            // and recompute it when the same suggestions
            // return. A genuinely new batch below still
            // cancels whatever it supersedes. The current
            // song/album priority launch still happens
            // right away.
            if (hasCurrentSong) {
                launchHomePrecompute(
                    currentSong, songCacheKey, priority = true
                )
                if (currentSong.albumId != -1L) {
                    launchHomePrecompute(
                        currentSong, albumCacheKey, priority = true
                    )
                }
            }
            return@LaunchedEffect
        }
        // Let Home settle first instead of competing with the
        // first composition / cover loads.
        delay(150.milliseconds)
        val sectionTargets =
            mutableListOf<List<Pair<Song, HomeHighlightCacheKey>>>()
        for (suggestion in suggestions) {
            val section = mutableListOf<Pair<Song, HomeHighlightCacheKey>>()
            when (suggestion.type) {
                ContentType.TopAlbums,
                ContentType.RecentAlbums -> {
                    for (album in suggestion.items.filterIsInstance<Album>()) {
                        if (album.id == -1L) continue
                        // The play button starts the first
                        // sorted track, so its color is the one
                        // needed on tap.
                        val firstSong = album.sortedSongs.firstOrNull()
                            ?: continue
                        section.add(
                            firstSong to HomeHighlightCacheKey(
                                id = album.id,
                                isAlbum = true,
                                mode = preferredMode,
                                background = albumBackground,
                                rawDateModified = 0L,
                                isNightMode = isNightMode,
                                identity = firstSong.volumeName.orEmpty()
                            )
                        )
                    }
                }

                ContentType.NotRecentlyPlayed -> {
                    for (song in suggestion.items.filterIsInstance<Song>()) {
                        section.add(
                            song to HomeHighlightCacheKey(
                                id = song.id,
                                isAlbum = false,
                                mode = preferredMode,
                                background = cardBackground,
                                rawDateModified = song.rawDateModified,
                                isNightMode = isNightMode,
                                identity = song.data
                            )
                        )
                    }
                }

                ContentType.TopTracks,
                ContentType.Favorites -> {
                    // Portrait For you tiles show no title, so
                    // only the landscape grid needs colors.
                    if (isLandscape) {
                        for (song in suggestion.items.filterIsInstance<Song>()) {
                            section.add(
                                song to HomeHighlightCacheKey(
                                    id = song.id,
                                    isAlbum = false,
                                    mode = preferredMode,
                                    background = cardBackground,
                                    rawDateModified = song.rawDateModified,
                                    isNightMode = isNightMode,
                                    identity = song.data
                                )
                            )
                        }
                    }
                }

                else -> {}
            }
            sectionTargets.add(section)
        }
        // Interleave the sections so the first (visible) items
        // of each section precompute before the off-screen
        // tail of any one section: tapping a visible Rediscover
        // song right after opening Home must not queue behind
        // every Listen now album in the semaphore.
        val targets = mutableListOf<Pair<Song, HomeHighlightCacheKey>>()
        // Current song/album first: their colors are the
        // ones on screen, ahead of every section item.
        if (hasCurrentSong) {
            targets.add(currentSong to songCacheKey)
            if (currentSong.albumId != -1L) {
                targets.add(currentSong to albumCacheKey)
            }
        }
        val maxSectionSize = sectionTargets.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxSectionSize) {
            for (section in sectionTargets) {
                section.getOrNull(index)?.let { targets.add(it) }
            }
        }
        val distinctTargets = targets.distinctBy { it.second }
        // Cancel jobs this batch supersedes (suggestions
        // or orientation changed) instead of letting them
        // run ahead of this batch in the semaphore queue.
        val desiredKeys = distinctTargets.map { it.second }.toSet()
        cancelStaleHomePrecomputeJobs { it !in desiredKeys }
        for ((song, cacheKey) in distinctTargets) {
            launchHomePrecompute(
                song, cacheKey,
                priority = cacheKey == songCacheKey ||
                    cacheKey == albumCacheKey
            )
        }
    }

    // Cover-edit eviction, Home's own copy: the tag editor
    // posts each in-place cover edit to the bus history.
    // Only entries for the edited songs/albums are evicted
    // from the retained cache (never a clear-all, which
    // would blink every Home title back to pending), their
    // in-flight precompute jobs are cancelled so a job
    // started from the old cover cannot re-store its
    // color, and only the affected current/suggestion
    // colors are recomputed. lastSeen lives in the
    // retained store, so an edit made while Home is away
    // is handled on return and handled edits are not
    // replayed on re-entry.
    val latestSuggestions by rememberUpdatedState(suggestions)
    LaunchedEffect(mediaEventBus) {
        mediaEventBus.coverArtChange.collect { history ->
            if (HomeHighlightColorStore
                    .lastSeenCoverArtVersion < 0L
            ) {
                // Seed on first emission only (bus
                // contract): a fresh store has an empty
                // cache and loads current art anyway.
                // Later collectors keep the retained
                // version, so edits made while Home was
                // away are still processed below.
                HomeHighlightColorStore.lastSeenCoverArtVersion =
                    history.lastOrNull()?.version ?: 0L
                return@collect
            }
            val unseen = history.filter {
                it.version >
                    HomeHighlightColorStore.lastSeenCoverArtVersion
            }
            if (unseen.isEmpty()) {
                return@collect
            }
            HomeHighlightColorStore.lastSeenCoverArtVersion =
                unseen.maxOf { it.version }
            val affectedSongIds = unseen
                .flatMap { it.songIds }.toSet()
            val affectedAlbumIds = unseen
                .flatMap { it.albumIds }.toSet()
            if (affectedSongIds.isEmpty() &&
                affectedAlbumIds.isEmpty()
            ) {
                return@collect
            }
            fun isAffected(key: HomeHighlightCacheKey): Boolean {
                return if (key.isAlbum) {
                    key.id in affectedAlbumIds
                } else {
                    key.id in affectedSongIds
                }
            }
            highlightColorCache.keys.filter { isAffected(it) }
                .forEach { highlightColorCache.remove(it) }
            cancelStaleHomePrecomputeJobs { isAffected(it) }
            val song = latestCurrentSong
            if (song.id != -1L &&
                (song.id in affectedSongIds ||
                    song.albumId in affectedAlbumIds)
            ) {
                staleScheme = latestColorScheme
            }
            // Eviction is a plain map write; bump so a
            // title showing the evicted color repaints
            // (pending default, never the stale color).
            highlightCacheVersion++
            val mode = latestPreferredMode
            if (mode != PlayerColorScheme.Mode.MaterialYou &&
                mode != PlayerColorScheme.Mode.MaterialYouEnhanced &&
                mode != PlayerColorScheme.Mode.VibrantColor &&
                mode != PlayerColorScheme.Mode.VibrantColorEnhanced
            ) {
                // Blue modes paint exact blue; nothing to
                // recompute.
                return@collect
            }
            // Recompute affected colors only: current
            // song/album first (priority, they are on
            // screen), then affected suggestion items.
            if (song.id != -1L) {
                // Either side affected also relaunches the
                // other current color: the stale-scheme
                // guard pends both titles, and a launch for
                // a key that was not evicted is a no-op
                // while its cached color remains.
                val currentAffected = song.id in affectedSongIds ||
                    song.albumId in affectedAlbumIds
                if (currentAffected) {
                    launchHomePrecompute(
                        song, latestSongCacheKey, priority = true
                    )
                    if (song.albumId != -1L) {
                        launchHomePrecompute(
                            song, latestAlbumCacheKey,
                            priority = true
                        )
                    }
                }
            }
            val targets =
                mutableListOf<Pair<Song, HomeHighlightCacheKey>>()
            for (suggestion in latestSuggestions) {
                when (suggestion.type) {
                    ContentType.TopAlbums,
                    ContentType.RecentAlbums -> {
                        for (album in suggestion.items
                            .filterIsInstance<Album>()) {
                            if (album.id !in affectedAlbumIds) {
                                continue
                            }
                            val firstSong = album.sortedSongs
                                .firstOrNull() ?: continue
                            targets.add(
                                firstSong to HomeHighlightCacheKey(
                                    id = album.id,
                                    isAlbum = true,
                                    mode = mode,
                                    background = albumBackground,
                                    rawDateModified = 0L,
                                    isNightMode = latestIsNightMode,
                                    identity = firstSong.volumeName
                                        .orEmpty()
                                )
                            )
                        }
                    }

                    ContentType.NotRecentlyPlayed -> {
                        for (item in suggestion.items
                            .filterIsInstance<Song>()) {
                            if (item.id !in affectedSongIds) {
                                continue
                            }
                            targets.add(
                                item to HomeHighlightCacheKey(
                                    id = item.id,
                                    isAlbum = false,
                                    mode = mode,
                                    background = latestCardBackground,
                                    rawDateModified =
                                        item.rawDateModified,
                                    isNightMode = latestIsNightMode,
                                    identity = item.data
                                )
                            )
                        }
                    }

                    ContentType.TopTracks,
                    ContentType.Favorites -> {
                        if (latestIsLandscape) {
                            for (item in suggestion.items
                                .filterIsInstance<Song>()) {
                                if (item.id !in affectedSongIds) {
                                    continue
                                }
                                targets.add(
                                    item to HomeHighlightCacheKey(
                                        id = item.id,
                                        isAlbum = false,
                                        mode = mode,
                                        background =
                                            latestCardBackground,
                                        rawDateModified =
                                            item.rawDateModified,
                                        isNightMode =
                                            latestIsNightMode,
                                        identity = item.data
                                    )
                                )
                            }
                        }
                    }

                    else -> {}
                }
            }
            for ((targetSong, cacheKey) in
                targets.distinctBy { it.second }) {
                launchHomePrecompute(targetSong, cacheKey)
            }
        }
    }

    val scrollingBehavior = rememberTopAppBarScrollBehavior(headerMode)

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger) {
            listState.animateScrollToItem(0)
            onScrollToTopDone()
        }
    }

    Scaffold(
        topBar = {
            BoomingMusicTopAppBar(
                title = {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                style = SpanStyle(color = MaterialTheme.colorScheme.onSurface)
                            ) { append("Booming") }
                            append(" ")
                            withStyle(
                                style = SpanStyle(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            ) { append("Music") }
                        }
                    )
                },
                actions = {
                    TopAppBarMenu(
                        items = listOf(
                            MenuItem.Button.Action(
                                icon = painterResource(R.drawable.ic_search_24dp),
                                text = stringResource(R.string.search_label),
                                onClick = onSearchClick
                            ),
                            MenuItem.Button.Action(
                                icon = painterResource(R.drawable.ic_settings_24dp),
                                text = stringResource(R.string.settings_title),
                                onClick = onSettingsClick
                            )
                        ),
                        colors = MenuDefaults.topAppBarMenuColors(
                            actionContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    )
                },
                headerMode = headerMode,
                scrollBehavior = scrollingBehavior,
                contentPadding = PaddingValues(end = 8.dp)
            )
        },
        // workaround: legacy View-based UI insets are conflicting with Compose's
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets
            .only(WindowInsetsSides.Vertical + WindowInsetsSides.Right),
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollingBehavior.nestedScrollConnection)
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when(val currentState = uiState) {
                is HomeUiState.Loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                is HomeUiState.Empty -> {
                    EmptyView(
                        icon = painterResource(R.drawable.ic_library_music_24dp),
                        title = stringResource(R.string.home_empty_title),
                        subtitle = stringResource(R.string.home_empty_subtitle),
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                is HomeUiState.Success -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = bottomContentPadding)
                    ) {
                        item { HomeTopActions(onActionClick = onActionClick) }
                        items(currentState.suggestions) { suggestion ->
                            SuggestionSection(
                                suggestion = suggestion,
                                currentSongId = if (hasCurrentSong) {
                                    currentSong.id
                                } else {
                                    Long.MIN_VALUE
                                },
                                currentSongData = if (hasCurrentSong) {
                                    currentSong.data
                                } else {
                                    ""
                                },
                                // An unindexed song has albumId
                                // -1; never let it match an
                                // album row.
                                currentAlbumId = if (hasCurrentSong &&
                                    currentSong.albumId != -1L
                                ) {
                                    currentSong.albumId
                                } else {
                                    Long.MIN_VALUE
                                },
                                songTitleColor = songTitleColor,
                                albumTitleColor = albumTitleColor,
                                onSongItemClick = onSongItemClick,
                                onItemClick = onItemClick,
                                onPlayAlbumClick = onPlayAlbumClick,
                                onShuffleClick = onShuffleClick,
                                onOpenClick = { onOpenSuggestion(suggestion) }
                            )
                        }
                    }
                }
            }
        }
    }
}
// Home title color helpers. Kept separate in this file, like
// each list adapter / Queue / Mini Player keeps its own: the
// shared controller that briefly replaced the Songs logic
// broke the Songs indicator while Search and Queue kept
// working.

// Blue (#55B7FE), same as the song lists: final in other
// modes / unusable scheme, never the pending interim.
private const val HOME_FALLBACK_BLUE = 0xFF55B7FE.toInt()
private const val HOME_HIGHLIGHT_CACHE_MAX = 128
private const val HOME_PRECOMPUTE_COVER_SIZE = 256
// Cap on queued+running Home precompute jobs (the
// semaphore separately caps concurrency at 3). Sized to
// cover a full landscape Home batch; the current
// song/album launch with priority and are never blocked
// by it, so the cap only drops the off-screen tail of an
// oversized batch.
private const val HOME_PRECOMPUTE_MAX_JOBS = 48

private data class HomeHighlightCacheKey(
    val id: Long,
    val isAlbum: Boolean,
    val mode: PlayerColorScheme.Mode,
    val background: Int,
    val rawDateModified: Long,
    val isNightMode: Boolean,
    // Identity beyond the id, which can collide across
    // volumes: song entries carry the song's data (file
    // path), album entries the computing track's
    // volumeName (or empty when unknown).
    val identity: String
)

// Home's retained highlight-color cache, kept in this
// file like the rest of Home's own indicator code. It
// survives leaving/returning to Home and rotation, so
// the batch is not recomputed on every visit. It holds
// only Int colors keyed by song/album id, mode,
// background and night mode — no Context, Activity, View
// or Song — and storeHomeHighlightColor caps it at
// HOME_HIGHLIGHT_CACHE_MAX entries, so it cannot leak or
// grow without bound. Precompute jobs themselves stay
// composition-scoped and are cancelled on leaving Home;
// only finished colors are retained. All access is from
// the main thread (composition, effects, and job
// completions in the composition scope).
private object HomeHighlightColorStore {
    val cache = mutableMapOf<HomeHighlightCacheKey, Int>()
    // Last cover-edit version already evicted from the
    // retained cache above. Retained with the cache: an
    // edit made while Home is away is still unseen on
    // return (its version is newer), while edits already
    // handled do not evict/recompute again on re-entry.
    // -1 = never seeded: the first collector seeds it
    // from the newest history entry (the cache is still
    // empty then, nothing to evict).
    var lastSeenCoverArtVersion: Long = -1L
}

// Home own LRU cache access: a color that is actually used
// becomes most-recent, so frequently shown Home colors are
// not evicted while stale entries remain.
private fun homeHighlightColorFromCache(
    cache: MutableMap<HomeHighlightCacheKey, Int>,
    cacheKey: HomeHighlightCacheKey
): Int? {
    val color = cache.remove(cacheKey) ?: return null
    cache[cacheKey] = color
    return color
}

private fun storeHomeHighlightColor(
    cache: MutableMap<HomeHighlightCacheKey, Int>,
    cacheKey: HomeHighlightCacheKey,
    color: Int,
    protectedKeys: Set<HomeHighlightCacheKey> = emptySet()
) {
    // Newly stored/updated colors become most-recent. Evict
    // least-recently-used entries only, never the just-stored
    // entry; the current song/album entries stay protected
    // while alternatives exist, and the 128 cap is always
    // enforced even if protected entries fill the cache.
    cache.remove(cacheKey)
    cache[cacheKey] = color
    while (cache.size > HOME_HIGHLIGHT_CACHE_MAX) {
        val eldest = cache.keys.firstOrNull {
            it != cacheKey && it !in protectedKeys
        } ?: cache.keys.firstOrNull {
            it != cacheKey
        } ?: break
        cache.remove(eldest)
    }
}

/**
 * Highlight color follows the player color mode: Material
 * You (and Enhanced) uses the Material You primary color,
 * Vibrant (and Enhanced) uses the player title color, every
 * other mode uses blue. Null means this song's scheme is
 * not ready yet: the caller shows the cached color or
 * the default color until it arrives, never the previous song's
 * color.
 */
private fun resolveHomeHighlightColor(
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
        else -> return HOME_FALLBACK_BLUE
    }
    if (scheme.mode != preferredMode || scheme.songId != songId) return null
    val usable = raw != 0 && Color.alpha(raw) != 0
    // Exact fallback blue, matching the other blue paths;
    // only real scheme colors go through contrast adjustment.
    if (!usable) return HOME_FALLBACK_BLUE
    return adjustHomeHighlightContrast(raw, background)
}

private fun adjustHomeHighlightContrast(raw: Int, background: Int): Int {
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
    val darken = ColorUtils.calculateContrast(Color.BLACK, background) >=
        ColorUtils.calculateContrast(Color.WHITE, background)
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
 * The same title color [resolveHomeHighlightColor] derives
 * from a generated scheme, computed directly from the cover
 * so it is ready before the song/album is tapped. A cover
 * that fails to load uses the error palette, matching the
 * scheme the player generates for a song without art.
 */
private suspend fun computeHomeHighlightColor(
    context: android.content.Context,
    song: Song,
    mode: PlayerColorScheme.Mode,
    background: Int
): Int? {
    val result = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context)
            .data(song)
            .size(HOME_PRECOMPUTE_COVER_SIZE)
            .build()
    )
    val palette = if (result is SuccessResult) {
        val bitmap = result.image.toBitmap()
        if (bitmap.isRecycled) return null
        PaletteProcessor.getPaletteColor(context, bitmap)
    } else {
        PaletteColor.errorColor(context)
    }
    // Generate the exact scheme the player would generate
    // for this palette and resolve through the same path, so
    // the precomputed color is identical to the scheme color
    // that replaces it (no subtle shift on scheme arrival).
    val scheme = PlayerColorScheme.autoColorScheme(context, palette, mode)
        .copy(songId = song.id)
    return resolveHomeHighlightColor(scheme, song.id, mode, background)
}
