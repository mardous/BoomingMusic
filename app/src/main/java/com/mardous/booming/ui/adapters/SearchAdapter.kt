/*
 * Copyright (c) 2024 Christians Martínez Alvarado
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

package com.mardous.booming.ui.adapters

import android.content.SharedPreferences
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.mardous.booming.R
import com.mardous.booming.coil.DEFAULT_GENRE_IMAGE
import com.mardous.booming.coil.albumImage
import com.mardous.booming.coil.artistImage
import com.mardous.booming.coil.placeholderDrawableRes
import com.mardous.booming.coil.playlistImage
import com.mardous.booming.coil.songImage
import com.mardous.booming.core.model.player.PlayerColorScheme
import com.mardous.booming.data.local.room.PlaylistWithSongs
import com.mardous.booming.data.model.Album
import com.mardous.booming.data.model.Artist
import com.mardous.booming.data.model.Genre
import com.mardous.booming.data.model.Song
import com.mardous.booming.extensions.media.albumInfo
import com.mardous.booming.extensions.media.artistInfo
import com.mardous.booming.extensions.media.asNumberOfSongs
import com.mardous.booming.extensions.media.displayArtistName
import com.mardous.booming.extensions.media.displayName
import com.mardous.booming.extensions.media.songInfo
import com.mardous.booming.extensions.resolveColor
import com.mardous.booming.ui.ISearchCallback
import com.mardous.booming.ui.component.base.AbsMultiSelectAdapter
import com.mardous.booming.ui.component.base.AbsSlidingMusicPanelActivity
import com.mardous.booming.ui.component.menu.OnClickMenu
import com.mardous.booming.ui.component.views.PlayingEqBarsView
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.util.NOW_PLAYING_SCREEN
import com.mardous.booming.util.Preferences
import java.util.Collections
import java.util.WeakHashMap
import kotlin.properties.Delegates
import kotlin.reflect.KProperty
import kotlinx.coroutines.Job
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.palette.PaletteProcessor
import com.mardous.booming.extensions.isNightMode
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.media3.common.Player
import com.mardous.booming.core.MediaEventBus
import org.koin.androidx.viewmodel.ext.android.getViewModel
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class SearchAdapter(
    private val activity: FragmentActivity,
    dataSet: List<Any>,
    private val callback: ISearchCallback? = null
) : AbsMultiSelectAdapter<SearchAdapter.ViewHolder, Song>(activity, R.menu.menu_media_selection), KoinComponent {

    var dataSet by Delegates.observable(dataSet) { _: KProperty<*>, _: List<Any>, _: List<Any> ->
        notifyDataSetChanged()
    }

    // Currently playing song indicator, self-contained in this
    // adapter (same pattern as SongAdapter build #57, kept
    // separate on purpose: the shared controller that replaced
    // the Songs logic broke the Songs list indicator).
    // Search own current-song identity: id + data (path).
    // The same MediaStore id can appear for different
    // files (and one file can be re-scanned under a
    // reused id), so id alone would light up the wrong
    // row; matching needs the id and, when both sides
    // carry one, the same data. Null = no current song
    // (empty queue, or playback ended). Kept separate
    // in this adapter, like the rest of its indicator code.
    private var searchPlayingIdentity: SearchPlayingIdentity? = null
    private val mediaEventBus: MediaEventBus by inject()
    // Last cover-edit version this adapter handled;
    // -1 = unseeded. The first history seen only sets
    // the baseline (the cache is still empty then);
    // later histories are diffed against it, so an
    // edit saved while this list was detached is
    // caught up synchronously on the next start.
    private var searchLastSeenCoverArtVersion = -1L
    // Scheme object that was current when the current
    // song's cover was edited in place: its colors
    // came from the old art, so while that exact
    // object is still the last scheme it must not be
    // re-stored or repainted (pending default in the
    // theme modes until the new scheme/precompute
    // arrives; blue modes are unaffected). A different
    // scheme object clears the guard.
    private var searchStaleColorScheme: PlayerColorScheme? = null
    private var isPlayingNow: Boolean = false
    // Null = pending: in Material You / Vibrant (and Enhanced)
    // modes, while the new song's scheme is still being
    // generated and no cached/precomputed color is ready, the
    // row keeps the default title color (and default EQ bars)
    // instead of painting blue and then jumping to the real
    // color — the blue blink. Blue is only the final color in
    // the other modes, where it needs no preload and cannot
    // blink. The previous song's color must never be reused
    // (the earlier overlap). The real color replaces the
    // default as soon as the scheme/precompute for this song
    // arrives.
    private var highlightColor: Int? = null
    private var playingStateJob: Job? = null
    // Real highlight colors by song+mode+background, so
    // replaying a song paints its actual color immediately
    // instead of waiting for scheme generation again.
    private val highlightColorCache = mutableMapOf<HighlightCacheKey, Int>()

    // Search own LRU cache access: a color that is actually
    // used, or newly stored, becomes most-recent; eviction
    // removes least-recently-used entries only, never the
    // just-stored entry, and always enforces the 128 cap.
    private fun searchHighlightColorFromCache(
        cacheKey: HighlightCacheKey
    ): Int? {
        val color = highlightColorCache.remove(cacheKey) ?: return null
        highlightColorCache[cacheKey] = color
        return color
    }

    private fun storeSearchHighlightColor(
        cacheKey: HighlightCacheKey,
        color: Int,
        protectedIdentity: SearchPlayingIdentity?
    ) {
        highlightColorCache.remove(cacheKey)
        highlightColorCache[cacheKey] = color
        while (highlightColorCache.size > HIGHLIGHT_CACHE_MAX) {
            val eldest = highlightColorCache.keys.firstOrNull {
                it != cacheKey &&
                    !searchIdentityMatchesKey(protectedIdentity, it)
            } ?: highlightColorCache.keys.firstOrNull {
                it != cacheKey
            } ?: break
            highlightColorCache.remove(eldest)
        }
    }
    // Scope of the playing-state collector, reused to precompute
    // highlight colors for visible rows (see below).
    private var indicatorScope: kotlinx.coroutines.CoroutineScope? = null
    private val precomputingKeys = mutableSetOf<HighlightCacheKey>()
    private val precomputeJobs = mutableMapOf<HighlightCacheKey, Job>()
    // Bookkeeping for priority promotion and cap refill
    // (this adapter's own copy): what each job computes,
    // its launch order, whether it holds a semaphore
    // permit already, and whether it launched with
    // priority. The backlog holds cap-dropped targets in
    // launch order so a finishing job can refill the
    // freed slot instead of the tail waiting for the next
    // bind/scroll batch.
    private val precomputeTargets =
        mutableMapOf<HighlightCacheKey, PrecomputeTarget>()
    private val precomputeSequences = mutableMapOf<HighlightCacheKey, Long>()
    private val runningPrecomputeJobs =
        mutableMapOf<HighlightCacheKey, Job>()
    private val priorityPrecomputeKeys = mutableSetOf<HighlightCacheKey>()
    private val precomputeBacklog =
        mutableMapOf<HighlightCacheKey, PrecomputeTarget>()
    private var nextPrecomputeSequence = 0L
    private var refillingPrecomputeBacklog = false
    // Palette extraction is CPU work on Dispatchers.Default;
    // cap it so a settled list does not flood that pool and
    // compete with the player's own scheme generation.
    private val precomputeSemaphore = Semaphore(3)

    private data class SearchPlayingIdentity(
        val id: Long,
        val data: String
    )

    private fun searchIdentityOf(song: Song): SearchPlayingIdentity? =
        if (song.id == -1L) null else SearchPlayingIdentity(song.id, song.data)

    // Id must match; data must match when both sides carry
    // one (an empty data means that side does not know the
    // path, so it cannot rule the row out).
    private fun searchIdentityMatches(
        identity: SearchPlayingIdentity?,
        song: Song
    ): Boolean =
        identity != null && song.id != -1L &&
            identity.id == song.id &&
            (identity.data.isEmpty() || song.data.isEmpty() ||
                identity.data == song.data)

    private fun searchIdentityMatchesKey(
        identity: SearchPlayingIdentity?,
        key: HighlightCacheKey
    ): Boolean =
        identity != null && identity.id == key.songId &&
            (identity.data.isEmpty() || key.data.isEmpty() ||
                identity.data == key.data)

    private fun searchIsThemeColorMode(
        mode: PlayerColorScheme.Mode
    ): Boolean =
        mode == PlayerColorScheme.Mode.MaterialYou ||
            mode == PlayerColorScheme.Mode.MaterialYouEnhanced ||
            mode == PlayerColorScheme.Mode.VibrantColor ||
            mode == PlayerColorScheme.Mode.VibrantColorEnhanced

    private data class SearchPlayingEmission(
        val song: Song,
        val isPlaying: Boolean,
        val scheme: PlayerColorScheme,
        val playbackState: Int
    )

    private data class HighlightCacheKey(
        val songId: Long,
        val data: String,
        val mode: PlayerColorScheme.Mode,
        val background: Int,
        val rawDateModified: Long,
        val isNightMode: Boolean
    )

    private data class PrecomputeTarget(
        val scope: kotlinx.coroutines.CoroutineScope,
        val song: Song,
        val mode: PlayerColorScheme.Mode,
        val background: Int
    )
    private val attachedRecyclerViews: MutableSet<RecyclerView> =
        Collections.newSetFromMap(WeakHashMap())
    // Search list own EQ gate (#31): a bound current row
    // always shows its EQ, settled or scrolling. No rect
    // test: bind can run before layout, when the EQ has no
    // size or on-screen rect yet, and a rect gate latched
    // such rows hidden until a scroll happened to refresh
    // them (build #86 regression). Off-screen/recycled
    // rows stop via detach/recycle, and the EQ view itself
    // cancels its animators while detached or INVISIBLE.
    // Kept separate in this adapter, like the rest of its
    // indicator code, so a change here cannot break
    // another screen's logic.
    // Gate states: 0 = hidden/stopped, 1 = playing,
    // 2 = paused (static small bars).
    private val searchEqGateStates = WeakHashMap<ViewHolder, Int>()
    private var searchEqSheetListenerRegistered = false
    private val searchEqSheetLayoutListener =
        View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            refreshSearchEqVisibility()
        }
    // Last collector emission, so a color-mode switch can
    // re-resolve immediately: the collector itself only
    // re-runs on song/isPlaying/scheme emissions, and a mode
    // change alone emits nothing until the scheme regenerates
    // (leaving the old mode's color, or blue, on the row).
    private var lastPlayingSong: Song? = null
    private var lastColorScheme: PlayerColorScheme? = null
    private var modeListenerRegistered = false
    private val modeChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == NOW_PLAYING_SCREEN ||
                key == Preferences.getNowPlayingColorSchemeKey(
                    Preferences.nowPlayingScreen
                )
            ) {
                refreshHighlightColorForModeChange()
            }
        }
    // Leak cleanup, kept in this adapter's own code: some
    // screens (Search, folder/genre/year detail, detail list)
    // never null the adapter when their view goes away, so
    // onDetachedFromRecyclerView never runs for them and the
    // preference listener, collector and precompute jobs would
    // stay registered/running for every visit. Window detach
    // is the signal those screens do give: stop everything
    // when no attached RecyclerView is in a window any more,
    // and start again on re-attach (tab switch, back-stack
    // return), seeding the current state first so the row
    // does not paint the stale song/color for a frame.
    private val windowAttachListeners =
        WeakHashMap<RecyclerView, View.OnAttachStateChangeListener>()
    private var playingIndicatorStarted = false
    private val precomputeRunnable = Runnable {
        precomputeVisibleHighlights()
    }

    private fun refreshHighlightColorForModeChange() {
        val preferredMode = Preferences.getNowPlayingColorSchemeMode(
            Preferences.nowPlayingScreen
        )
        // Cancel old-mode precompute jobs right away, so the
        // new mode's current/visible colors are not stuck
        // behind a stale queue in the semaphore. In a blue
        // (other) mode this cancels every theme-mode job.
        cancelStalePrecomputeJobs { it.mode != preferredMode }
        // Schedule next: even if there is nothing to
        // re-resolve yet, visible rows should precompute in
        // the new mode instead of waiting for the next bind.
        scheduleHighlightPrecompute()
        val song = lastPlayingSong ?: return
        val scheme = lastColorScheme ?: return
        if (!searchIdentityMatches(searchPlayingIdentity, song)) return
        val background = highlightBackground()
        val cacheKey = HighlightCacheKey(
            song.id, song.data, preferredMode, background,
            song.rawDateModified, activity.isNightMode
        )
        // New mode not ready yet: cached/precomputed color for
        // that mode, or null (pending default) — never the
        // old mode's color. Other modes resolve to exact blue
        // directly, as their final color.
        // Stale-scheme guard (cover edited in place): the
        // exact scheme object from before the edit must not
        // repaint its old-art color in a theme mode; the
        // pending default / newly precomputed color stands
        // until a fresh scheme arrives. Blue is unchanged.
        val resolvedColor = if (scheme === searchStaleColorScheme &&
            searchIsThemeColorMode(preferredMode)
        ) {
            null
        } else {
            resolveHighlightColor(
                scheme, song.id, preferredMode, background
            )
        }
        val newColor = resolvedColor
            ?: searchHighlightColorFromCache(cacheKey)
        if (newColor != highlightColor) {
            highlightColor = newColor
            updatePlayingRows(searchPlayingIdentity, searchPlayingIdentity)
        }
        scheduleHighlightPrecompute()
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerViews.add(recyclerView)
        if (recyclerView !in windowAttachListeners) {
            // The listener captures only this adapter, never the
            // RecyclerView (it arrives as the callback view), so
            // the weak map key can still be collected.
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    val attached = view as? RecyclerView ?: return
                    if (attached in attachedRecyclerViews) {
                        startPlayingIndicator(attached, seedCurrentState = true)
                    }
                }

                override fun onViewDetachedFromWindow(view: View) {
                    val detached = view as? RecyclerView ?: return
                    // isAttachedToWindow is still true inside
                    // this callback, so exclude the detaching
                    // view explicitly.
                    if (attachedRecyclerViews.none {
                            it !== detached && it.isAttachedToWindow
                        }
                    ) {
                        stopPlayingIndicator()
                    } else {
                        // The scheduled precompute may be queued
                        // on the detaching view, where it would
                        // sit until re-attach and block scheduling
                        // for the view that is still showing.
                        cancelScheduledPrecompute()
                        scheduleHighlightPrecompute(exclude = detached)
                    }
                }
            }
            windowAttachListeners[recyclerView] = listener
            recyclerView.addOnAttachStateChangeListener(listener)
        }
        startPlayingIndicator(recyclerView)
    }

    private fun startPlayingIndicator(
        recyclerView: RecyclerView,
        seedCurrentState: Boolean = false
    ) {
        val lifecycleOwner = recyclerView.findViewTreeLifecycleOwner()
        if (lifecycleOwner?.lifecycle?.currentState == Lifecycle.State.DESTROYED) {
            return
        }
        registerSearchEqSheetListener()
        if (!modeListenerRegistered) {
            Preferences.registerOnSharedPreferenceChangeListener(
                modeChangeListener
            )
            modeListenerRegistered = true
        }
        if (playingStateJob?.isActive == true) {
            // Refresh the precompute scope: the first view may be
            // gone while this RecyclerView is still alive.
            indicatorScope = lifecycleOwner?.lifecycleScope
                ?: activity.lifecycleScope
            // Cover may have been edited while this view was
            // away: catch up synchronously, before any
            // repaint below can use the old-art color.
            handleSearchCoverArtChanges(mediaEventBus.coverArtChange.value)
            // Mode may have changed while detached (listener
            // was unregistered): re-resolve before repainting.
            refreshHighlightColorForModeChange()
            updatePlayingRows(searchPlayingIdentity, searchPlayingIdentity)
            scheduleHighlightPrecompute()
            return
        }
        // Collect in the view's lifecycle when available so the
        // collector dies with the fragment view even where the
        // fragment never nulls the adapter; activity scope would
        // leak one collector per visit to those screens.
        val scope = lifecycleOwner?.lifecycleScope
            ?: activity.lifecycleScope
        indicatorScope = scope
        val playerViewModel = activity.getViewModel<PlayerViewModel>()
        // Synchronous cover-edit catch-up before seeding /
        // collecting, so a restart never paints the old-art
        // color for a frame. On the very first start this
        // only seeds the version baseline (empty cache).
        handleSearchCoverArtChanges(mediaEventBus.coverArtChange.value)
        if (seedCurrentState && playingIndicatorStarted) {
            // Restart after a window-detach stop: seed the
            // current state synchronously, before the
            // re-attached rows bind, so they do not paint the
            // stale song/color while the collector restarts.
            // An empty song seeds too: this only runs on a
            // restart, where the flow value is the retained
            // last state, so empty means the queue really was
            // cleared while detached and the stale indicator
            // must clear instead of painting for a frame.
            applyPlayingState(
                playerViewModel.currentSong,
                playerViewModel.isPlaying,
                playerViewModel.colorScheme,
                playerViewModel.playbackState
            )
        }
        playingIndicatorStarted = true
        playingStateJob = scope.launch {
            // Cover-edit history, collected inside the playing
            // indicator job so it starts/stops with it. The
            // version diff makes the synchronous catch-up
            // above and this collector agree (no double
            // eviction, no missed edit while detached).
            launch {
                mediaEventBus.coverArtChange.collect { history ->
                    handleSearchCoverArtChanges(history)
                }
            }
            combine(
                playerViewModel.currentSongFlow,
                playerViewModel.isPlayingFlow,
                playerViewModel.colorSchemeFlow,
                playerViewModel.playbackStateFlow
            ) { song, isPlaying, scheme, playbackState ->
                SearchPlayingEmission(song, isPlaying, scheme, playbackState)
            }.collect { emission ->
                applyPlayingState(
                    emission.song, emission.isPlaying,
                    emission.scheme, emission.playbackState
                )
            }
        }
        // Restarting after a window-detach stop rebinds no
        // rows, so nothing else would schedule neighbour
        // precompute until the next scroll/bind.
        scheduleHighlightPrecompute()
    }

    private fun applyPlayingState(
        song: Song,
        isPlaying: Boolean,
        scheme: PlayerColorScheme,
        playbackState: Int
    ) {
        lastPlayingSong = song
        lastColorScheme = scheme
        if (scheme !== searchStaleColorScheme) {
            // A different scheme object than the one from
            // before the cover edit: the stale guard has
            // done its job.
            searchStaleColorScheme = null
        }
        // Ended and not actually playing: the song is no
        // longer active, so clear the indicator instead of
        // leaving it looking paused forever. isPlaying wins
        // over a stale ENDED (audio rendering is the truth),
        // and IDLE with a current song falls through as a
        // paused indicator (IDLE is also the flow's initial
        // value before the first controller sync).
        if (playbackState == Player.STATE_ENDED && !isPlaying) {
            if (searchPlayingIdentity == null && !isPlayingNow &&
                highlightColor == null
            ) {
                return
            }
            val oldIdentity = searchPlayingIdentity
            searchPlayingIdentity = null
            isPlayingNow = false
            highlightColor = null
            updatePlayingRows(oldIdentity, null)
            return
        }
        val preferredMode = Preferences.getNowPlayingColorSchemeMode(
            Preferences.nowPlayingScreen
        )
        val background = highlightBackground()
        val cacheKey = HighlightCacheKey(
            song.id, song.data, preferredMode, background,
            song.rawDateModified, activity.isNightMode
        )
        // Stale-scheme guard (cover edited in place): the
        // exact scheme object from before the edit carries
        // old-art colors, so in a theme mode it resolves to
        // pending (cached/precomputed new color or default)
        // and is never re-stored. Blue modes are unchanged:
        // blue does not come from the scheme.
        val resolvedColor = if (scheme === searchStaleColorScheme &&
            searchIsThemeColorMode(preferredMode)
        ) {
            null
        } else {
            resolveHighlightColor(
                scheme, song.id, preferredMode, background
            )
        }
        val identity = searchIdentityOf(song)
        if (resolvedColor != null &&
            scheme.mode == preferredMode && scheme.songId == song.id
        ) {
            storeSearchHighlightColor(
                cacheKey, resolvedColor, identity
            )
        }
        // Pending scheme: cached/precomputed real
        // color, or null (default title/EQ color)
        // if it is not ready yet — never blue
        // interim in the theme modes, and never
        // the previous song's color. Other modes
        // resolve to blue directly above, as
        // their final color.
        val newColor = resolvedColor
            ?: searchHighlightColorFromCache(cacheKey)
        if (identity == searchPlayingIdentity && isPlaying == isPlayingNow &&
            newColor == highlightColor
        ) {
            return
        }
        val oldIdentity = searchPlayingIdentity
        searchPlayingIdentity = identity
        isPlayingNow = isPlaying
        highlightColor = newColor
        updatePlayingRows(oldIdentity, searchPlayingIdentity)
    }

    // In-place cover edit: the song keeps its id and
    // dateModified, so cached highlight colors keyed by
    // them would keep painting the old art's color. Evict
    // only the affected songs' keys (the edited songs, plus
    // album mates in this list / the current song when the
    // edited art is their album art), cancel their
    // precompute jobs, and recompute from the new art.
    // Other songs' cached colors are untouched. This
    // adapter's own copy, like the rest of its indicator
    // code.
    private fun handleSearchCoverArtChanges(
        history: List<MediaEventBus.CoverArtChange>
    ) {
        val latestVersion = history.maxOfOrNull { it.version }
        if (searchLastSeenCoverArtVersion == -1L) {
            // Unseeded: baseline only. The cache is empty on
            // first start, and current art is what any
            // precompute from here on will read. An empty
            // history seeds to 0 so the first real edit is
            // not mistaken for the baseline.
            searchLastSeenCoverArtVersion = latestVersion ?: 0L
            return
        }
        val newChanges = history.filter {
            it.version > searchLastSeenCoverArtVersion
        }
        if (newChanges.isEmpty()) return
        searchLastSeenCoverArtVersion = newChanges.maxOf { it.version }
        val affectedIds = mutableSetOf<Long>()
        val editedAlbumIds = mutableSetOf<Long>()
        for (change in newChanges) {
            affectedIds.addAll(change.songIds)
            editedAlbumIds.addAll(change.albumIds)
        }
        if (editedAlbumIds.isNotEmpty()) {
            for (item in dataSet.filterIsInstance<Song>()) {
                if (item.albumId in editedAlbumIds) {
                    affectedIds.add(item.id)
                }
            }
            lastPlayingSong?.let { current ->
                if (current.albumId in editedAlbumIds) {
                    affectedIds.add(current.id)
                }
            }
        }
        if (affectedIds.isEmpty()) return
        highlightColorCache.keys.removeAll {
            it.songId in affectedIds
        }
        cancelStalePrecomputeJobs { it.songId in affectedIds }
        val currentIdentity = searchPlayingIdentity
        if (currentIdentity != null &&
            currentIdentity.id in affectedIds
        ) {
            // The scheme on screen came from the old art:
            // guard that exact object, drop to the pending
            // default in the theme modes (blue unchanged),
            // and let the rescheduled precompute / fresh
            // scheme repaint with the new art's color.
            searchStaleColorScheme = lastColorScheme
            val mode = Preferences.getNowPlayingColorSchemeMode(
                Preferences.nowPlayingScreen
            )
            if (searchIsThemeColorMode(mode) &&
                highlightColor != null
            ) {
                highlightColor = null
                updatePlayingRows(currentIdentity, currentIdentity)
            }
        }
        scheduleHighlightPrecompute()
    }

    private fun cancelScheduledPrecompute() {
        attachedRecyclerViews.forEach {
            it.removeCallbacks(precomputeRunnable)
        }
    }

    // Cancel precompute jobs that are no longer wanted (old
    // mode, or rows scrolled away from): left running, they
    // hold semaphore permits and queue ahead of the colors
    // that are actually about to be shown. Removing the
    // dedupe key here lets the song recompute if it is
    // wanted again; each job's finally is identity-checked,
    // so a cancelled job cannot drop a newer job's entry.
    // This adapter's own copy, like the rest of its
    // indicator code.
    private fun cancelStalePrecomputeJobs(
        isStale: (HighlightCacheKey) -> Boolean
    ) {
        val staleKeys = precomputeJobs.keys.filter(isStale)
        for (key in staleKeys) {
            precomputeJobs.remove(key)?.cancel()
            precomputingKeys.remove(key)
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

    // The current song's job may already be queued from an
    // earlier batch, behind every waiter launched before
    // it (the semaphore queue is FIFO, so dedupe alone
    // keeps that old position). Promote it: cancel every
    // still-queued non-priority waiter (ahead of it and
    // behind it, or the relaunched job would queue behind
    // the ones that were behind), relaunch the current
    // song first, then relaunch the displaced waiters in
    // their original order. Jobs already holding a permit
    // are never touched. After promotion the current job
    // is the earliest queued waiter, so repeat batches do
    // not promote (and churn) again.
    private fun promotePrecomputeJob(
        cacheKey: HighlightCacheKey,
        target: PrecomputeTarget
    ) {
        if (cacheKey in runningPrecomputeJobs) return
        val sequence = precomputeSequences[cacheKey] ?: return
        val queuedKeys = precomputeJobs.keys.filter { key ->
            key != cacheKey &&
                key !in runningPrecomputeJobs &&
                key !in priorityPrecomputeKeys
        }
        if (queuedKeys.none {
                (precomputeSequences[it] ?: Long.MAX_VALUE) < sequence
            }
        ) {
            return
        }
        val displaced = queuedKeys
            .sortedBy { precomputeSequences[it] ?: Long.MAX_VALUE }
            .mapNotNull { key ->
                precomputeTargets[key]?.let { key to it }
            }
        for (key in queuedKeys + cacheKey) {
            precomputeJobs.remove(key)?.cancel()
            precomputingKeys.remove(key)
            precomputeTargets.remove(key)
            precomputeSequences.remove(key)
            priorityPrecomputeKeys.remove(key)
        }
        // Displaced waiters that hit the cap on relaunch
        // belong ahead of the older cap-dropped backlog.
        val olderBacklog = precomputeBacklog.toMap()
        precomputeBacklog.clear()
        precomputeHighlight(
            target.scope, target.song, target.mode,
            target.background, priority = true
        )
        for ((_, displacedTarget) in displaced) {
            precomputeHighlight(
                displacedTarget.scope.takeIf { it.isActive }
                    ?: target.scope,
                displacedTarget.song,
                displacedTarget.mode, displacedTarget.background
            )
        }
        for ((key, backlogTarget) in olderBacklog) {
            if (key !in precomputeBacklog) {
                precomputeBacklog[key] = backlogTarget
            }
        }
    }

    // A job finished and freed a cap slot: launch the
    // oldest cap-dropped targets that are still wanted
    // (stale ones were pruned by cancelStalePrecomputeJobs
    // on the batch/mode change that superseded them).
    // Only cap-dropped targets ever enter the backlog, so
    // a color that computed to null or failed is not
    // retried here and refill cannot loop.
    private fun refillPrecomputeBacklog() {
        if (refillingPrecomputeBacklog) return
        refillingPrecomputeBacklog = true
        try {
            while (precomputeJobs.size < PRECOMPUTE_MAX_JOBS &&
                precomputeBacklog.isNotEmpty()
            ) {
                val (cacheKey, target) =
                    precomputeBacklog.entries.first()
                precomputeBacklog.remove(cacheKey)
                if (cacheKey in highlightColorCache ||
                    cacheKey in precomputeJobs
                ) {
                    continue
                }
                val scope = target.scope.takeIf { it.isActive }
                    ?: indicatorScope?.takeIf { it.isActive }
                    ?: continue
                precomputeHighlight(
                    scope, target.song, target.mode, target.background
                )
            }
        } finally {
            refillingPrecomputeBacklog = false
        }
    }

    private fun stopPlayingIndicator() {
        unregisterSearchEqSheetListener()
        cancelScheduledPrecompute()
        playingStateJob?.cancel()
        playingStateJob = null
        indicatorScope = null
        // Clear the backlog before cancelling, so the
        // cancelled jobs' completion handlers refill
        // nothing into a stopped indicator.
        precomputeBacklog.clear()
        precomputeJobs.values.forEach { it.cancel() }
        precomputeJobs.clear()
        precomputeTargets.clear()
        precomputeSequences.clear()
        runningPrecomputeJobs.clear()
        priorityPrecomputeKeys.clear()
        // A job cancelled before its body dispatched never
        // runs its finally; without this its dedupe key
        // would block precompute for that song forever on
        // a reused adapter instance.
        precomputingKeys.clear()
        if (modeListenerRegistered) {
            Preferences.unregisterOnSharedPreferenceChangeListener(
                modeChangeListener
            )
            modeListenerRegistered = false
        }
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        cancelScheduledPrecompute()
        windowAttachListeners.remove(recyclerView)?.let {
            recyclerView.removeOnAttachStateChangeListener(it)
        }
        attachedRecyclerViews.remove(recyclerView)
        if (attachedRecyclerViews.isEmpty()) {
            stopPlayingIndicator()
        } else {
            scheduleHighlightPrecompute()
        }
        super.onDetachedFromRecyclerView(recyclerView)
    }

    override fun onViewAttachedToWindow(holder: ViewHolder) {
        super.onViewAttachedToWindow(holder)
        // Re-check after attach so a row bound while the
        // player was expanded, or before playback state
        // settled, paints its EQ without needing a scroll.
        holder.itemView.post {
            refreshSearchEqVisibility(forceHolder = holder)
        }
    }

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        // Off-screen/recycled rows never keep animating.
        holder.playingEq?.showSmallBars()
        searchEqGateStates[holder] = 0
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.playingEq?.apply {
            isInvisible = true
            showSmallBars()
            contentDescription = null
        }
        searchEqGateStates[holder] = 0
        super.onViewRecycled(holder)
    }

    private fun registerSearchEqSheetListener() {
        if (searchEqSheetListenerRegistered) return
        val sheet = (activity as? AbsSlidingMusicPanelActivity)
            ?.slidingPanel ?: return
        sheet.addOnLayoutChangeListener(searchEqSheetLayoutListener)
        searchEqSheetListenerRegistered = true
    }

    private fun unregisterSearchEqSheetListener() {
        if (!searchEqSheetListenerRegistered) return
        (activity as? AbsSlidingMusicPanelActivity)?.slidingPanel
            ?.removeOnLayoutChangeListener(searchEqSheetLayoutListener)
        searchEqSheetListenerRegistered = false
    }

    // Search list own coverage check: only the fully
    // expanded player covers this list. Panel state is
    // exact, unlike a sheet rect, so a settled visible
    // row can never be misread as covered. The sheet
    // layout listener refreshes the gate as the player
    // expands/collapses; while dragging/settling the
    // list is partly visible again, so the EQ resumes.
    private fun searchEqPlayerExpanded(): Boolean =
        (activity as? AbsSlidingMusicPanelActivity)
            ?.panelState == BottomSheetBehavior.STATE_EXPANDED

    // Search list own gate: current + unchecked + player
    // not expanded always shows the EQ: animating while
    // actually playing (settled or scrolling), static
    // small bars while paused/buffering/transition.
    // Checked, non-current, or covered by the expanded
    // player stops immediately (INVISIBLE also cancels
    // the settle animation, so a covered row does not
    // keep redrawing while it shrinks). The reserved
    // slot size never changes, so the title width does
    // not shift.
    private fun applySearchEqVisibility(
        holder: ViewHolder,
        song: Song,
        isChecked: Boolean,
        force: Boolean = false
    ) {
        val eq = holder.playingEq ?: return
        val isCurrentSong = searchIdentityMatches(searchPlayingIdentity, song)
        val state = when {
            !isCurrentSong || isChecked -> 0
            searchEqPlayerExpanded() -> 0
            isPlayingNow -> 1
            else -> 2
        }
        if (!force && searchEqGateStates[holder] == state) return
        searchEqGateStates[holder] = state
        when (state) {
            1 -> {
                eq.isInvisible = false
                eq.isAnimating = true
            }
            2 -> {
                eq.isInvisible = false
                eq.showSmallBars()
            }
            else -> {
                if (isCurrentSong && !isChecked && isPlayingNow) {
                    // Covered/off-screen while playing:
                    // INVISIBLE cancels the animators at
                    // once (no unseen redraw, not even the
                    // settle) and snaps activity to full,
                    // so uncovering resumes at full height.
                    eq.isAnimating = true
                    eq.isInvisible = true
                } else {
                    eq.isAnimating = false
                    eq.isInvisible = true
                }
            }
        }
    }

    private fun refreshSearchEqVisibility(
        forceHolder: ViewHolder? = null
    ) {
        for (recyclerView in attachedRecyclerViews.toList()) {
            if (!recyclerView.isAttachedToWindow) continue
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                if (child.layoutParams !is RecyclerView.LayoutParams) {
                    continue
                }
                val holder = try {
                    recyclerView.getChildViewHolder(child)
                } catch (e: ClassCastException) {
                    continue
                } as? ViewHolder ?: continue
                if (holder.bindingAdapter !== this) continue
                val position = holder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) continue
                val song = dataSet.getOrNull(position) as? Song
                if (song == null) {
                    if (holder === forceHolder ||
                        searchEqGateStates[holder] != 0
                    ) {
                        clearPlayingIndicator(holder)
                    }
                    continue
                }
                applySearchEqVisibility(
                    holder,
                    song,
                    isChecked(song),
                    force = holder === forceHolder
                )
            }
        }
    }

    /**
     * Update visible song rows directly on their holders (a
     * notifyItemChanged would run the change crossfade and draw
     * the old-colored title over the new one). Matching rows
     * that are not visible get a payload notify so a cached
     * holder cannot scroll back in with stale color/EQ.
     */
    private fun updatePlayingRows(
        oldIdentity: SearchPlayingIdentity?,
        newIdentity: SearchPlayingIdentity?
    ) {
        val computing = attachedRecyclerViews.firstOrNull { it.isComputingLayout }
        if (computing != null) {
            computing.post {
                updatePlayingRows(oldIdentity, newIdentity)
            }
            return
        }
        val visiblePositions = mutableSetOf<Int>()
        for (recyclerView in attachedRecyclerViews.toList()) {
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                if (child.layoutParams !is RecyclerView.LayoutParams) continue
                val holder = try {
                    recyclerView.getChildViewHolder(child)
                } catch (e: ClassCastException) {
                    continue
                } as? ViewHolder ?: continue
                if (holder.bindingAdapter !== this) continue
                val position = holder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) continue
                visiblePositions.add(position)
                val song = dataSet.getOrNull(position) as? Song ?: continue
                if (searchIdentityMatches(oldIdentity, song) ||
                    searchIdentityMatches(newIdentity, song)
                ) {
                    bindPlayingIndicator(holder, song, isChecked(song))
                }
            }
        }
        dataSet.forEachIndexed { index, item ->
            if (item is Song &&
                (searchIdentityMatches(oldIdentity, item) ||
                    searchIdentityMatches(newIdentity, item)) &&
                index !in visiblePositions
            ) {
                notifyItemChanged(index, PAYLOAD_PLAYING_STATE)
            }
        }
    }

    /**
     * Highlight color follows the player color mode: Material
     * You (and Enhanced) uses the Material You primary color,
     * Vibrant (and Enhanced) uses the player title color, every
     * other mode uses blue. Null means this song's scheme is
     * not ready yet; never returns the previous song's color.
     */
    private fun resolveHighlightColor(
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
            else -> return FALLBACK_BLUE
        }
        if (scheme.mode != preferredMode || scheme.songId != songId) return null
        val usable = raw != 0 && android.graphics.Color.alpha(raw) != 0
        if (!usable) return FALLBACK_BLUE
        return adjustHighlightContrast(raw, background)
    }

    /**
     * Precompute the real highlight color for the visible rows
     * (plus a few neighbours, for next/auto-advance) before any
     * of them is clicked. Without this, a first-time song paints
     * the default color while its scheme generates and then
     * jumps to the real color. With the
     * color already cached, the click paints the real color
     * directly. This code is duplicated in each list adapter on
     * purpose (separate code per place): the shared controller
     * that replaced the Songs logic broke the Songs indicator
     * while Search/Queue kept working.
     */
    private fun scheduleHighlightPrecompute(exclude: RecyclerView? = null) {
        // Only queue on a view that is in a window: a runnable
        // queued on a detached view only runs when it
        // re-attaches (if ever) and blocks scheduling for the
        // showing view meanwhile. Window attach schedules
        // again, so nothing is lost by skipping here.
        val recyclerView = attachedRecyclerViews.firstOrNull {
            it !== exclude && it.isAttachedToWindow
        } ?: return
        // True debounce: every bind/scroll activity resets
        // the timer, so a batch only fires once activity has
        // settled for the full delay. Before, the first bind
        // armed a fixed timer and a fresh batch launched
        // roughly every delay throughout a fling, queueing
        // palette work for rows that had already flown past.
        cancelScheduledPrecompute()
        recyclerView.postDelayed(precomputeRunnable, PRECOMPUTE_DELAY_MS)
    }

    private fun precomputeVisibleHighlights() {
        // A scope whose lifecycle ended while this adapter
        // lives on another view would swallow the precompute
        // jobs (cancelled scope, body never runs, dedupe key
        // stuck): fall back to a showing view's scope.
        val scope = indicatorScope?.takeIf { it.isActive }
            ?: attachedRecyclerViews.firstOrNull { it.isAttachedToWindow }
                ?.findViewTreeLifecycleOwner()?.lifecycleScope
                ?.takeIf { it.isActive }
                ?.also { indicatorScope = it }
            ?: return
        val mode = Preferences.getNowPlayingColorSchemeMode(
            Preferences.nowPlayingScreen
        )
        // Other modes paint exact blue as their final color, so
        // there is nothing to precompute for them.
        if (mode != PlayerColorScheme.Mode.MaterialYou &&
            mode != PlayerColorScheme.Mode.MaterialYouEnhanced &&
            mode != PlayerColorScheme.Mode.VibrantColor &&
            mode != PlayerColorScheme.Mode.VibrantColorEnhanced
        ) {
            // Blue modes need no precompute: drop any
            // theme-mode jobs still queued from before.
            cancelStalePrecomputeJobs { true }
            return
        }
        val background = highlightBackground()
        val visiblePositions = mutableListOf<Int>()
        for (recyclerView in attachedRecyclerViews.toList()) {
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                if (child.layoutParams !is RecyclerView.LayoutParams) continue
                val holder = try {
                    recyclerView.getChildViewHolder(child)
                } catch (e: ClassCastException) {
                    continue
                } as? ViewHolder ?: continue
                if (holder.bindingAdapter !== this) continue
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    visiblePositions.add(position)
                }
            }
        }
        if (visiblePositions.isEmpty()) return
        val from = (visiblePositions.min() - 2).coerceAtLeast(0)
        val to = (visiblePositions.max() + 3).coerceAtMost(dataSet.size - 1)
        // Priority order: the current song first (its color
        // is the one on screen), then the visible rows in
        // order, then the neighbours. Launching in plain
        // position order queued the current song behind
        // off-screen neighbours above it.
        val orderedSongs = mutableListOf<Song>()
        val seenIdentities = mutableSetOf<SearchPlayingIdentity>()
        fun addSong(song: Song?) {
            val identity = song?.let { searchIdentityOf(it) }
            if (song != null && identity != null &&
                seenIdentities.add(identity)
            ) {
                orderedSongs.add(song)
            }
        }
        addSong(lastPlayingSong?.takeIf {
            searchIdentityMatches(searchPlayingIdentity, it)
        })
        for (position in visiblePositions.sorted()) {
            addSong(dataSet.getOrNull(position) as? Song)
        }
        for (index in from..to) {
            addSong(dataSet.getOrNull(index) as? Song)
        }
        // Cancel jobs for rows/modes this batch supersedes
        // (scrolled away, dataset changed) instead of
        // letting them run to completion ahead of this
        // batch in the semaphore queue.
        val desiredKeys = orderedSongs.map { song ->
            HighlightCacheKey(
                song.id, song.data, mode, background,
                song.rawDateModified, activity.isNightMode
            )
        }.toSet()
        cancelStalePrecomputeJobs { it !in desiredKeys }
        for (song in orderedSongs) {
            // The current song launches with priority: the
            // cap can never drop it, and an already-queued
            // job for it is promoted ahead of the waiters.
            precomputeHighlight(
                scope, song, mode, background,
                priority = searchIdentityMatches(searchPlayingIdentity, song)
            )
        }
    }

    private fun precomputeHighlight(
        scope: kotlinx.coroutines.CoroutineScope,
        song: Song,
        mode: PlayerColorScheme.Mode,
        background: Int,
        priority: Boolean = false
    ) {
        if (song.id == -1L) return
        val cacheKey = HighlightCacheKey(
            song.id, song.data, mode, background,
            song.rawDateModified, activity.isNightMode
        )
        if (cacheKey in highlightColorCache) {
            precomputeBacklog.remove(cacheKey)
            return
        }
        val target = PrecomputeTarget(scope, song, mode, background)
        if (cacheKey in precomputeJobs) {
            // Already queued from an earlier batch: a
            // priority request promotes it instead of
            // leaving it at its old FIFO position.
            if (priority) {
                promotePrecomputeJob(cacheKey, target)
            }
            return
        }
        // Bound the queue, not just the concurrency: the
        // semaphore caps running jobs, but without this cap
        // every batch could queue unbounded waiters behind
        // it. Priority order above means the cap only ever
        // drops the lowest-priority tail of a batch, and
        // the current song launches with priority so the
        // cap can never drop the color on screen. Dropped
        // targets wait in the backlog and refill as jobs
        // finish, instead of needing the next batch.
        if (!priority && precomputeJobs.size >= PRECOMPUTE_MAX_JOBS) {
            if (cacheKey !in precomputeBacklog) {
                precomputeBacklog[cacheKey] = target
            }
            return
        }
        if (!precomputingKeys.add(cacheKey)) {
            return
        }
        precomputeBacklog.remove(cacheKey)
        // LAZY + assign-then-start: the body could otherwise
        // finish (or throw) before the job is in the map, and
        // its identity-checked finally would leave the dedupe
        // key behind.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val color = precomputeSemaphore.withPermit {
                    // Permit held from here: promotion must
                    // not cancel this job as a mere waiter.
                    runningPrecomputeJobs[cacheKey] =
                        currentCoroutineContext()[Job]!!
                    try {
                        computeHighlightColor(song, mode, background)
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
                if (!currentCoroutineContext().isActive) {
                    return@launch
                }
                if (color != null) {
                    // No clear-all eviction from precompute: a
                    // scrolling list would thrash the cache and
                    // drop colors that are about to be used.
                    // LRU eviction when full (never the
                    // current song's or just-stored color), so a color
                    // repainted below is always stored: an
                    // unstored repaint would flip back to the
                    // default color on the next collector
                    // emission (e.g. play/pause) while the
                    // scheme is still pending.
                    storeSearchHighlightColor(
                        cacheKey, color, searchPlayingIdentity
                    )
                    // The song became current before its color was
                    // ready and the row is showing the default
                    // color (pending): repaint with the real
                    // color right away instead of waiting for
                    // the scheme.
                    if (searchIdentityMatches(searchPlayingIdentity, song) &&
                        highlightColor == null &&
                        Preferences.getNowPlayingColorSchemeMode(
                            Preferences.nowPlayingScreen
                        ) == mode
                    ) {
                        highlightColor = color
                        updatePlayingRows(
                            searchIdentityOf(song), searchIdentityOf(song)
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Precompute is best-effort: the pending
                // default color and the scheme color still
                // apply as before.
            } finally {
                // Identity-checked: a cancelled old job must
                // not drop a newer job's dedupe entry.
                if (precomputeJobs[cacheKey] ===
                    currentCoroutineContext()[Job]
                ) {
                    precomputeJobs.remove(cacheKey)
                    precomputingKeys.remove(cacheKey)
                    precomputeTargets.remove(cacheKey)
                    precomputeSequences.remove(cacheKey)
                    priorityPrecomputeKeys.remove(cacheKey)
                }
            }
        }
        precomputeJobs[cacheKey] = job
        precomputeTargets[cacheKey] = target
        precomputeSequences[cacheKey] = nextPrecomputeSequence++
        if (priority) {
            priorityPrecomputeKeys.add(cacheKey)
        }
        job.invokeOnCompletion {
            // Identity-checked cleanup for a job cancelled
            // before its body dispatched (its finally never
            // ran), then refill the freed cap slot from the
            // backlog. A stale-cancelled job was already
            // removed above, so it only refills targets
            // that are still wanted.
            if (precomputeJobs[cacheKey] === job) {
                precomputeJobs.remove(cacheKey)
                precomputingKeys.remove(cacheKey)
                precomputeTargets.remove(cacheKey)
                precomputeSequences.remove(cacheKey)
                priorityPrecomputeKeys.remove(cacheKey)
            }
            refillPrecomputeBacklog()
        }
        job.start()
    }

    /**
     * The same highlight color [resolveHighlightColor] derives
     * from a generated scheme, computed directly from the cover
     * so it is ready before the song is played: Vibrant uses the
     * palette primary text color, Material You uses the Monet
     * primary seeded by the palette vibrant color. A cover that
     * fails to load uses the error palette, matching the scheme
     * the player generates for a song without art.
     */
    private suspend fun computeHighlightColor(
        song: Song,
        mode: PlayerColorScheme.Mode,
        background: Int
    ): Int? {
        val result = SingletonImageLoader.get(activity).execute(
            ImageRequest.Builder(activity)
                .data(song)
                .size(PRECOMPUTE_COVER_SIZE)
                .build()
        )
        val palette = if (result is SuccessResult) {
            val bitmap = result.image.toBitmap()
            if (bitmap.isRecycled) return null
            PaletteProcessor.getPaletteColor(activity, bitmap)
        } else {
            PaletteColor.errorColor(activity)
        }
        // Generate the exact scheme the player would generate
        // for this palette and resolve through the same path, so
        // the precomputed color is identical to the scheme color
        // that replaces it (no subtle shift on scheme arrival).
        val scheme = PlayerColorScheme.autoColorScheme(activity, palette, mode)
            .copy(songId = song.id)
        return resolveHighlightColor(scheme, song.id, mode, background)
    }

    // Background the highlight is contrast-checked against:
    // surfaceContainerLow, the elevated-card color. It is the
    // harder case than the plain list surface in both themes
    // (darker in light, lighter in dark), so a title readable
    // against it stays readable on surface rows too.
    private fun highlightBackground(): Int = activity.resolveColor(
        com.google.android.material.R.attr.colorSurfaceContainerLow
    )

    private fun adjustHighlightContrast(raw: Int, background: Int): Int {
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

    private fun bindPlayingIndicator(holder: ViewHolder, song: Song, isChecked: Boolean) {
        val isCurrentSong = searchIdentityMatches(searchPlayingIdentity, song)
        // Null highlightColor = pending theme color: title
        // and EQ keep the default color until it is ready.
        val color = if (isCurrentSong) highlightColor else null
        val titleColor = color ?: holder.defaultTitleColor
        titleColor?.let { holder.title?.setTextColor(it) }
        holder.playingEq?.apply {
            // Search list own code: the EQ slot is always
            // reserved (INVISIBLE, never GONE) so the title
            // width does not shift when the EQ appears or
            // disappears on song change.
            isInvisible = !(isCurrentSong && !isChecked)
            contentDescription = when {
                !isCurrentSong -> null
                isPlayingNow -> "Now playing"
                else -> "Paused"
            }
            if (isCurrentSong) {
                setBarsColor(
                    color ?: holder.defaultTitleColor
                        ?: holder.text?.currentTextColor ?: 0
                )
                // Search list own code: animate only while audio is
                // actually playing. Paused, buffering and the
                // song-change transition (isPlayingNow false
                // until the new song really starts) settle to
                // all-small bars instead of freezing mid-height;
                // playback starting grows them back smoothly.
                // Search list own code: a bound current row
                // always shows its EQ, settled or scrolling.
                // Animate only while audio is actually
                // playing; paused, buffering and the
                // song-change transition settle to
                // all-small bars. Only the expanded player
                // covering the list stops it unseen.
                applySearchEqVisibility(
                    holder, song, isChecked, force = true
                )
            } else {
                applySearchEqVisibility(
                    holder, song, isChecked, force = true
                )
            }
        }
    }

    private fun clearPlayingIndicator(holder: ViewHolder) {
        holder.defaultTitleColor?.let { holder.title?.setTextColor(it) }
        holder.playingEq?.apply {
            // Search list own code: non-song rows reserve the
            // same EQ slot, so song and album/artist rows line
            // up and nothing shifts between them.
            isInvisible = true
            // Recycled/non-song row: reset to all-small bars so
            // it can never scroll back frozen mid-height.
            showSmallBars()
            contentDescription = null
        }
        searchEqGateStates[holder] = 0
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_PLAYING_STATE)) {
            val song = dataSet.getOrNull(position) as? Song
            if (song != null) {
                bindPlayingIndicator(holder, song, isChecked(song))
                return
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun getIdentifier(position: Int): Song? {
        val item = dataSet[position]
        return item as? Song
    }

    override fun getName(item: Song): String {
        return item.title
    }

    override fun onMultipleItemAction(menuItem: MenuItem, selection: List<Song>) {
        callback?.onMultipleItemAction(menuItem, selection)
    }

    override fun getItemViewType(position: Int): Int {
        if (dataSet[position] is Album) return ALBUM
        if (dataSet[position] is Artist) return ARTIST
        if (dataSet[position] is Song) return SONG
        if (dataSet[position] is PlaylistWithSongs) return PLAYLIST
        return if (dataSet[position] is Genre) GENRE else HEADER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        if (viewType == HEADER) {
            return ViewHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.sub_header, parent, false), viewType
            )
        }
        return ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_list, parent, false), viewType)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        when (getItemViewType(position)) {
            ALBUM -> {
                clearPlayingIndicator(holder)
                val album = dataSet[position] as Album
                holder.title?.text = album.name.displayArtistName()
                holder.text?.text = album.albumInfo()
                holder.image?.let {
                    it.transitionName = album.id.toString()
                    it.albumImage(album)
                }
            }

            ARTIST -> {
                clearPlayingIndicator(holder)
                val artist = dataSet[position] as Artist
                holder.title?.text = artist.displayName()
                holder.text?.text = artist.artistInfo(holder.itemView.context)
                holder.image?.let {
                    it.transitionName = if (artist.isAlbumArtist) artist.name else artist.id.toString()
                    it.artistImage(artist)
                }
            }

            SONG -> {
                val song = dataSet[position] as Song
                val isChecked = isChecked(song)
                holder.isActivated = isChecked
                holder.menu?.isGone = isChecked
                holder.title?.text = song.title
                holder.text?.text = song.songInfo()
                bindPlayingIndicator(holder, song, isChecked)
                holder.image?.songImage(song)
                scheduleHighlightPrecompute()
            }

            PLAYLIST -> {
                clearPlayingIndicator(holder)
                val playlist = dataSet[position] as PlaylistWithSongs
                holder.title?.text = playlist.playlistEntity.playlistName
                holder.text?.text = playlist.songCount.asNumberOfSongs(holder.itemView.context)
                holder.image?.playlistImage(playlist)
            }

            GENRE -> {
                clearPlayingIndicator(holder)
                val genre = dataSet[position] as Genre
                holder.title?.text = genre.name
                holder.text?.text = genre.songCount.asNumberOfSongs(holder.itemView.context)
                holder.image?.load(genre) {
                    placeholderDrawableRes(holder.image.context, DEFAULT_GENRE_IMAGE)
                }
            }

            else -> {
                clearPlayingIndicator(holder)
                holder.title?.text = dataSet[position].toString()
            }
        }
    }

    override fun getItemCount(): Int {
        return dataSet.size
    }

    inner class ViewHolder(itemView: View, private val itemViewType: Int) :
        RecyclerView.ViewHolder(itemView), View.OnClickListener, View.OnLongClickListener {
        
        val image: ImageView? = itemView.findViewById(R.id.image)
        val title: TextView? = itemView.findViewById(R.id.title)
        val text: TextView? = itemView.findViewById(R.id.text)
        val menu: View? = itemView.findViewById(R.id.menu)
        val playingEq: PlayingEqBarsView? = itemView.findViewById(R.id.playing_eq)
        /** Title color from the layout, captured before any bind
         * so the highlight can be removed cleanly on recycle. */
        val defaultTitleColor: Int? = title?.currentTextColor

        init {
            itemView.setOnClickListener(this)
            itemView.setOnLongClickListener(this)
            // Ensure long click is enabled
            itemView.isLongClickable = true
        }

        var isActivated: Boolean
            get() = itemView.isActivated
            set(activated) {
                itemView.isActivated = activated
            }

        private val sharedElements: Array<Pair<View, String>>
            get() = arrayOf(image!! to image.transitionName)

        override fun onClick(view: View) {
            val item = dataSet[bindingAdapterPosition]
            when (itemViewType) {
                ALBUM -> callback?.albumClick(item as Album, sharedElements)
                ARTIST -> callback?.artistClick(item as Artist, sharedElements)
                SONG -> {
                    val song = item as Song
                    if (isInQuickSelectMode) {
                        toggleChecked(bindingAdapterPosition)
                    } else {
                        callback?.songClick(song, dataSet)
                    }
                }
                GENRE -> callback?.genreClick(item as Genre)
                PLAYLIST -> callback?.playlistClick(item as PlaylistWithSongs)
            }
        }

        override fun onLongClick(view: View): Boolean {
            return when (itemViewType) {
                SONG -> toggleChecked(bindingAdapterPosition)
                else -> menu?.let {
                    it.callOnClick()
                    true
                } ?: false
            }
        }

        private val menuRes = when (itemViewType) {
            SONG -> R.menu.menu_item_song
            ALBUM -> R.menu.menu_item_album
            ARTIST -> R.menu.menu_item_artist
            PLAYLIST -> R.menu.menu_item_playlist
            else -> 0
        }

        init {
            menu?.apply {
                visibility = if (menuRes != 0) {
                    setOnClickListener(object : OnClickMenu() {
                        override val popupMenuRes: Int
                            get() = menuRes

                        override fun onPreparePopup(menu: Menu) {
                            menu.removeItem(R.id.action_play)
                        }

                        override fun onMenuItemClick(item: MenuItem): Boolean {
                            when (val data = dataSet[bindingAdapterPosition]) {
                                is Song -> return callback?.songMenuItemClick(data, item) ?: false
                                is Album -> return callback?.albumMenuItemClick(data, item, sharedElements) ?: false
                                is Artist -> return callback?.artistMenuItemClick(data, item, sharedElements) ?: false
                                is PlaylistWithSongs -> return callback?.playlistMenuItemClick(data, item) ?: false
                            }
                            return false
                        }
                    })
                    View.VISIBLE
                } else {
                    View.GONE
                }
            }
        }
    }

    companion object {
        // Blue (#55B7FE), same as the Songs list: final in
        // other modes / unusable scheme, never pending.
        private const val FALLBACK_BLUE = 0xFF55B7FE.toInt()
        private const val PAYLOAD_PLAYING_STATE = "playing_state"
        private const val HIGHLIGHT_CACHE_MAX = 128
        private const val PRECOMPUTE_DELAY_MS = 150L
        private const val PRECOMPUTE_MAX_JOBS = 48
        private const val PRECOMPUTE_COVER_SIZE = 256
        private const val HEADER = 0
        private const val ALBUM = 1
        private const val ARTIST = 2
        private const val SONG = 3
        private const val PLAYLIST = 4
        private const val GENRE = 5
    }
}