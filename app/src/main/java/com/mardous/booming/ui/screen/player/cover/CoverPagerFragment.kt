/*
 * Copyright (c) 2025 Christians Martínez Alvarado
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

package com.mardous.booming.ui.screen.player.cover

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.animation.doOnEnd
import androidx.core.animation.doOnStart
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.viewpager.widget.ViewPager
import com.mardous.booming.R
import com.mardous.booming.core.MediaEventBus
import com.mardous.booming.core.model.PaletteColor
import com.mardous.booming.core.model.theme.NowPlayingScreen
import com.mardous.booming.data.model.Song
import com.mardous.booming.databinding.FragmentPlayerAlbumCoverBinding
import com.mardous.booming.extensions.isLandscape
import com.mardous.booming.extensions.keepScreenOn
import com.mardous.booming.extensions.launchAndRepeatWithViewLifecycle
import com.mardous.booming.extensions.navigation.findActivityNavController
import com.mardous.booming.extensions.resources.BOOMING_ANIM_TIME
import com.mardous.booming.ui.adapters.pager.CustomFragmentStatePagerAdapter
import com.mardous.booming.ui.component.base.AbsPlayerFragment
import com.mardous.booming.ui.component.transform.CarouselPagerTransformer
import com.mardous.booming.ui.screen.player.PlayerGesturesController
import com.mardous.booming.ui.screen.player.PlayerGesturesController.GestureType
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.ui.screen.player.cover.page.ImageFragment
import com.mardous.booming.ui.screen.player.cover.page.ImageFragment.ColorReceiver
import com.mardous.booming.util.CAROUSEL_EFFECT
import com.mardous.booming.util.Preferences
import com.mardous.booming.util.SWIPE_ON_COVER
import kotlinx.coroutines.FlowPreview
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel

/**
 * Cover pager's own song identity: id + data (path) + volume.
 * The same MediaStore id can appear for different files on
 * different volumes (and one file can be re-scanned under a
 * reused id), so id alone kept the previous file's artwork and
 * palette when the queue was replaced with a same-id entry.
 * A missing path/volume is unknown, not a wildcard: it cannot
 * prove two same-id entries are the same file, so it never
 * matches (the page is recreated with its own artwork instead
 * of inheriting a possibly different file's). Kept separate
 * here, no shared helper.
 */
internal data class CoverSongIdentity(
    val id: Long,
    val data: String,
    val volume: String
)

private fun coverIdentityOf(song: Song): CoverSongIdentity =
    CoverSongIdentity(song.id, song.data, song.volumeName.orEmpty())

private fun coverIdentitiesMatch(
    first: CoverSongIdentity,
    second: CoverSongIdentity
): Boolean =
    first.id == second.id &&
        first.data.isNotEmpty() &&
        first.data == second.data &&
        first.volume == second.volume

@SuppressLint("ClickableViewAccessibility")
class CoverPagerFragment : Fragment(R.layout.fragment_player_album_cover),
    ViewPager.OnPageChangeListener,
    SharedPreferences.OnSharedPreferenceChangeListener,
    NavController.OnDestinationChangedListener {

    private val playerViewModel: PlayerViewModel by activityViewModel()
    private val mediaEventBus: MediaEventBus by inject()

    private var _binding: FragmentPlayerAlbumCoverBinding? = null
    private val binding get() = _binding!!
    private val viewPager get() = binding.viewPager

    private var gesturesController: PlayerGesturesController? = null

    private var navController: NavController? = null
    private var coverLyricsFragment: CoverLyricsFragment? = null
    // Read fresh, not cached: the now-playing style can change while
    // this fragment instance lives (settings), and a cached value
    // made the preference listener watch the wrong style's color
    // scheme key and apply the wrong style's transition/lyrics rules.
    private val nps: NowPlayingScreen
        get() = Preferences.nowPlayingScreen

    private var isAnimatingLyrics: Boolean = false
    private val isLyricsViewVisible: Boolean
        get() = _binding?.coverLyricsFragment?.isVisible == true
    private var isShowLyricsOnCover: Boolean
        get() = Preferences.showLyricsOnCover
        set(value) { Preferences.showLyricsOnCover = value }

    val isAllowedToLoadLyrics: Boolean
        get() = nps.supportsCoverLyrics

    private var callbacks: Callbacks? = null

    // Visual pager position, -1 until the pager first selects a page
    // for this view. Reset on view destruction so a preference
    // callback or stale receiver cannot request a color for a
    // position from a previous queue/view.
    private var currentPosition = -1
    // Monotonic token identifying the latest color request. A
    // palette that arrives for a superseded request (queue replaced
    // at the same position, page changed, view destroyed) is
    // dropped instead of being tagged as the new song.
    private var colorRequestToken = 0L
    // Set while a queue change (shuffle toggle, reorder, new queue)
    // is being applied to the pager: the position emission that
    // accompanies it must jump straight to the current page instead
    // of smooth-scrolling across covers, which flashed other covers
    // (and, with the old adapter replacement, blinked the current
    // cover out and back in) on every shuffle toggle.
    private var suppressPositionAnimation = false
    // Genuine transition count (next/previous, auto-advance,
    // repeat) at the last cover position this pager applied.
    // A position move may only smooth-scroll when the count has
    // changed since: a shuffle toggle / queue reorder moves the
    // current song's visual position without a genuine
    // transition, and if the suppress flag above was cleared
    // early (pre-draw while the pager was still settling) that
    // move used to slide like a next/previous. -1 until the
    // first position is applied, which always jumps.
    private var lastCoverTransitionCount = -1L
    // Token + target for a position move held briefly to let a
    // genuine transition register: the position emission can
    // reach this collector before the controller callback that
    // increments genuineTransitionCount, so an adjacent move
    // with an unchanged count is rechecked after a short delay
    // instead of jumping (which would eat the next/previous
    // slide) or animating (which is the shuffle race). A newer
    // queue/position emission or view destruction supersedes it.
    private var pendingCoverMoveToken = 0L
    private var pendingCoverMoveTarget = -1
    // The user grabbed the pager while a cover move was held:
    // its recheck will not move the pager, so the scroll-idle
    // settle owns landing on the current page instead. Without
    // a drag, idle must not pre-empt the recheck (rapid
    // next/previous taps settle between slides).
    private var pendingCoverMoveDragged = false
    // Depth of programmatic setCurrentItem calls currently on the
    // stack. ViewPager dispatches onPageSelected synchronously from
    // setCurrentItem, and that dispatch must never be mistaken for
    // a user swipe: during a shuffle toggle / queue reorder the
    // pager is moved to the current song's new visual position,
    // and treating that move as a swipe seeked playback to
    // whatever song sat at the selected position in the new order
    // (the song changed / restarted on every shuffle toggle).
    // Only a selection that arrives outside a programmatic move,
    // outside a queue update, and against an up-to-date adapter
    // may seek.
    private var programmaticSelectionDepth = 0
    // True from applying a reordered/replaced queue to the adapter
    // until the following pre-draw settles the pager on the
    // current page. Selections dispatched by the ViewPager itself
    // while its data set changes (dataSetChanged/populate) fall in
    // this window and likewise must not seek.
    private var applyingQueueUpdate = false
    // User is dragging the pager: queue emissions must not yank it
    // back to the current page mid-swipe.
    private var pagerScrollState = ViewPager.SCROLL_STATE_IDLE
    // Lyrics show/hide requested while the previous animation was
    // still running (e.g. collapse during show): applied when it
    // ends instead of being dropped, which left lyrics up over the
    // collapsed player.
    private var pendingLyricsVisible: Boolean? = null
    private var pendingLyricsPermanent: Boolean = false
    // Last cover-edit version this pager handled; -1 until the
    // first emission, which only seeds the baseline from the
    // newest history entry (a freshly created pager loads
    // current art anyway). The history is state, so edits
    // saved while the tag editor activity had this fragment
    // stopped are unioned on return, not just the latest one.
    private var lastSeenCoverArtVersion = -1L

    private fun ViewPager.setCurrentItemProgrammatically(item: Int, smoothScroll: Boolean) {
        programmaticSelectionDepth++
        try {
            setCurrentItem(item, smoothScroll)
        } finally {
            programmaticSelectionDepth--
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentPlayerAlbumCoverBinding.bind(view)
        coverLyricsFragment =
            childFragmentManager.findFragmentById(R.id.coverLyricsFragment) as? CoverLyricsFragment
        navController = findActivityNavController(R.id.fragment_container)
        navController?.addOnDestinationChangedListener(this)
        setupPageTransformer()
        setupEventObserver()
        Preferences.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation without view recreation (configChanges) left the
        // portrait carousel layout/transformer in landscape and
        // vice versa.
        if (_binding != null) {
            applyCurrentTransition()
        }
    }

    override fun onDestinationChanged(
        controller: NavController,
        destination: NavDestination,
        arguments: androidx.savedstate.SavedState?
    ) {
        if (isLyricsViewVisible && isShowLyricsOnCover) {
            // If the user opens any of queue, sound settings or song details dialogs
            // we must ensure that we don't keep the screen on unnecessarily.
            activity?.keepScreenOn(destination.navigatorName != "dialog" && playerViewModel.isPlaying)
        }
    }

    private fun applyCurrentTransition() {
        if (_binding == null || context == null) return
        if (nps.supportsCarouselEffect && Preferences.isCarouselEffect && !resources.isLandscape) {
            val metrics = resources.displayMetrics
            val ratio = metrics.heightPixels.toFloat() / metrics.widthPixels.toFloat()
            // dp, not raw px: 40px was a sliver on high-density
            // screens and a third of the width on low-density ones.
            val paddingDp = if (ratio >= 1.777f) 40 else 100
            val padding = (paddingDp * metrics.density).toInt()
            viewPager.clipToPadding = false
            viewPager.setPadding(padding, 0, padding, 0)
            viewPager.pageMargin = 0
            viewPager.offscreenPageLimit = 1 // Only adjacent pages are visible in carousel
            viewPager.setPageTransformer(false, CarouselPagerTransformer(viewPager.context))
        } else {
            val (transformer, reverse) = Preferences.getNowPlayingTransition(nps)
                .transformerFactory(R.id.player_image)
            // Undo the carousel layout, or toggling it off left the
            // pager padded/clipped for the rest of the view's life.
            viewPager.clipToPadding = true
            viewPager.setPadding(0, 0, 0, 0)
            viewPager.pageMargin = 0
            viewPager.offscreenPageLimit = 2 // Parallax and other transitions need more pages
            viewPager.setPageTransformer(reverse, transformer)
        }
    }

    private fun setupPageTransformer() {
        val gesturesListener = (parentFragment as? AbsPlayerFragment)
        if (gesturesListener != null) {
            gesturesController = PlayerGesturesController(
                context = viewPager.context,
                acceptedGestures = setOf(
                    GestureType.Tap,
                    GestureType.DoubleTap(GestureType.DoubleTap.TYPE_CENTER),
                    GestureType.DoubleTap(GestureType.DoubleTap.TYPE_LEFT_EDGE),
                    GestureType.DoubleTap(GestureType.DoubleTap.TYPE_RIGHT_EDGE),
                    GestureType.LongPress
                ),
                listener = gesturesListener
            )
            viewPager.setOnTouchListener(gesturesController)
        }
    }

    @OptIn(FlowPreview::class)
    private fun setupEventObserver() {
        viewPager.addOnPageChangeListener(this)
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.queueFlow.collect { queue ->
                _binding?.viewPager?.let { pager ->
                    val adapter = pager.adapter as? AlbumCoverPagerAdapter
                    if (adapter == null) {
                        // First load also jumps: animating from page 0
                        // to the current song flashed covers on open.
                        suppressPositionAnimation = true
                        applyingQueueUpdate = true
                        pendingCoverMoveToken++
                        pendingCoverMoveTarget = -1
                        pager.adapter =
                            AlbumCoverPagerAdapter(parentFragmentManager, queue)
                        applyCurrentTransition()
                    } else if (adapter.hasSameSongs(queue) &&
                        adapter.hasSameMetadata(queue)
                    ) {
                        // Same queue re-emitted (MediaStore scan, play
                        // count, favorite toggle): settling the pager
                        // again yanked it out of an in-progress swipe
                        // and re-requested the scheme for nothing.
                        return@let
                    } else if (!adapter.hasSameSongs(queue) ||
                        !adapter.hasSameMetadata(queue)
                    ) {
                        // Reuse the adapter and move the existing page
                        // fragments to their new positions instead of
                        // replacing the adapter: replacing it destroyed
                        // the visible cover fragment and recreated it,
                        // so the cover blinked on every shuffle toggle
                        // / queue reorder even though the song did not
                        // change. The transformer is left as-is for the
                        // same reason (re-applying it relayouts pages).
                        suppressPositionAnimation = true
                        applyingQueueUpdate = true
                        pendingCoverMoveToken++
                        pendingCoverMoveTarget = -1
                        adapter.updateData(queue)
                    }
                    pager.doOnPreDraw {
                        // The view may have been destroyed (and a new
                        // pager created) before this pre-draw fires.
                        if (_binding?.viewPager !== pager) return@doOnPreDraw
                        val itemCount = pager.adapter?.count ?: 0
                        // Never coerce an invalid current position
                        // (undefined, or past a shrunken queue) into
                        // page 0 and select it: that selection was
                        // read as a swipe and seeked to the first
                        // song. Wait for a valid position emission,
                        // keeping the suppress/applying flags set
                        // until then: clearing them here let the
                        // later valid position smooth-scroll from
                        // page 0 across every cover in between.
                        val target = playerViewModel.position.current
                        if (target !in 0 until itemCount) {
                            return@doOnPreDraw
                        }
                        if (pagerScrollState != ViewPager.SCROLL_STATE_IDLE) {
                            // Dragging/settling: clearing the flags
                            // here without moving let the position
                            // emission that followed smooth-scroll
                            // like a next/previous (the shuffle
                            // toggle race). Keep them set; the
                            // scroll-idle settle jumps to the
                            // current page and clears them there.
                            return@doOnPreDraw
                        }
                        suppressPositionAnimation = false
                        applyingQueueUpdate = false
                        lastCoverTransitionCount =
                            playerViewModel.genuineTransitionCount
                        if (pager.currentItem != target) {
                            pager.setCurrentItemProgrammatically(target, false)
                        }
                        // Re-request the current page's scheme
                        // without any chance of seeking: this is
                        // a programmatic re-selection, not a swipe.
                        programmaticSelectionDepth++
                        try {
                            onPageSelected(target)
                        } finally {
                            programmaticSelectionDepth--
                        }
                    }
                }
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.positionFlow.collect { position ->
                _binding?.viewPager?.let { pager ->
                    val adapter = pager.adapter as? AlbumCoverPagerAdapter
                    val itemCount = adapter?.count ?: 0
                    if (adapter != null &&
                        position.current in 0 until itemCount &&
                        pager.currentItem == position.current &&
                        adapter.hasSameSongs(playerViewModel.queue)
                    ) {
                        // Valid target already showing: release the
                        // suppress flags kept for it, unless the
                        // pager is still dragging/settling — clearing
                        // them mid-scroll let a following shuffle
                        // position emission slide like a song change.
                        // The scroll-idle settle clears them instead.
                        lastCoverTransitionCount =
                            playerViewModel.genuineTransitionCount
                        pendingCoverMoveToken++
                        pendingCoverMoveTarget = -1
                        if (pagerScrollState == ViewPager.SCROLL_STATE_IDLE) {
                            suppressPositionAnimation = false
                            applyingQueueUpdate = false
                        }
                    }
                    if (adapter != null &&
                        position.current in 0 until itemCount &&
                        pager.currentItem != position.current
                    ) {
                        // A position change that is not a song change
                        // (shuffle toggle / reorder moving the current
                        // song, or next/previous onto a duplicate of
                        // the same song) must not smooth-scroll: the
                        // cover is the same, and scrolling flashed the
                        // covers in between.
                        if (!adapter.hasSameSongs(playerViewModel.queue)) {
                            // Stale adapter: the queue emission that
                            // goes with this position has not been
                            // applied yet. Moving now would land on
                            // the wrong cover for a frame; the queue
                            // collector jumps to the right page.
                            return@let
                        }
                        if ((suppressPositionAnimation || applyingQueueUpdate) &&
                            pagerScrollState != ViewPager.SCROLL_STATE_IDLE
                        ) {
                            // Queue change landing mid-drag/settle:
                            // do not yank the pager or clear the
                            // flags here. The scroll-idle settle
                            // jumps to the current page.
                            return@let
                        }
                        val sameSong = adapter.hasSameCoverIdentity(
                            pager.currentItem, position.current
                        )
                        // Far moves (queue tap, shuffle landing far
                        // away) jump instead of smooth-scrolling
                        // through the whole queue: the scroll flashed
                        // covers and janked on large queues.
                        val distance = kotlin.math.abs(
                            position.current - pager.currentItem
                        )
                        // Only a genuine transition (next/previous,
                        // auto-advance, repeat wrap) may slide the
                        // cover. A shuffle toggle / reorder moves
                        // the position without one, so it jumps even
                        // if the suppress flag was cleared early.
                        val genuineChanged = lastCoverTransitionCount != -1L &&
                            playerViewModel.genuineTransitionCount !=
                            lastCoverTransitionCount
                        val couldAnimate = !suppressPositionAnimation &&
                            !sameSong && distance <= 2 &&
                            pagerScrollState != ViewPager.SCROLL_STATE_DRAGGING
                        if (couldAnimate && !genuineChanged &&
                            lastCoverTransitionCount != -1L
                        ) {
                            // The position emission can beat the
                            // controller callback that counts the
                            // genuine transition. Hold the move
                            // briefly and recheck: animate only if
                            // the count has changed by then, jump
                            // otherwise (shuffle/reorder race).
                            val token = ++pendingCoverMoveToken
                            val target = position.current
                            pendingCoverMoveTarget = target
                            pendingCoverMoveDragged = false
                            pager.postDelayed({
                                if (token != pendingCoverMoveToken ||
                                    _binding?.viewPager !== pager
                                ) {
                                    return@postDelayed
                                }
                                pendingCoverMoveTarget = -1
                                val currentAdapter =
                                    pager.adapter as? AlbumCoverPagerAdapter
                                        ?: return@postDelayed
                                if (playerViewModel.position.current != target ||
                                    pager.currentItem == target ||
                                    target !in 0 until currentAdapter.count ||
                                    !currentAdapter.hasSameSongs(
                                        playerViewModel.queue
                                    ) ||
                                    pagerScrollState ==
                                    ViewPager.SCROLL_STATE_DRAGGING
                                ) {
                                    // Superseded, already there, or
                                    // the user grabbed the pager: the
                                    // scroll-idle settle / next
                                    // emission owns the position now.
                                    return@postDelayed
                                }
                                val animate =
                                    playerViewModel.genuineTransitionCount !=
                                        lastCoverTransitionCount &&
                                        !suppressPositionAnimation &&
                                        !currentAdapter.hasSameCoverIdentity(
                                            pager.currentItem, target
                                        ) &&
                                        kotlin.math.abs(
                                            target - pager.currentItem
                                        ) <= 2
                                pager.setCurrentItemProgrammatically(
                                    target, animate
                                )
                                lastCoverTransitionCount =
                                    playerViewModel.genuineTransitionCount
                                suppressPositionAnimation = false
                                applyingQueueUpdate = false
                            }, COVER_MOVE_RECHECK_MS)
                            return@let
                        }
                        pendingCoverMoveToken++
                        pendingCoverMoveTarget = -1
                        pager.setCurrentItemProgrammatically(
                            position.current, couldAnimate && genuineChanged
                        )
                        // A valid target has now been applied; the
                        // suppress flag kept for it (see the queue
                        // collector) must not eat the next genuine
                        // swipe animation.
                        lastCoverTransitionCount =
                            playerViewModel.genuineTransitionCount
                        suppressPositionAnimation = false
                        applyingQueueUpdate = false
                    }
                }
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.isPlayingFlow.collect { isPlaying ->
                // Pausing must release the screen-on flag; the old
                // collector ignored the value and kept it on.
                activity?.keepScreenOn(
                    isPlaying && isShowLyricsOnCover && isLyricsViewVisible
                )
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            // A tag edit (new cover) keeps the same queue song
            // objects with the old dateModified, so no queue
            // emission ever refreshes these pages and the old
            // cover stayed up after saving. The tag editor
            // evicts the image caches before posting; force
            // the instantiated pages to reload and, when the
            // current song is affected, re-request its palette
            // so the color scheme follows the new art too.
            mediaEventBus.coverArtChange.collect { history ->
                if (lastSeenCoverArtVersion == -1L) {
                    lastSeenCoverArtVersion =
                        history.lastOrNull()?.version ?: 0L
                    return@collect
                }
                // Union every edit missed while stopped; the
                // bounded history keeps more than the latest.
                val missed = history.filter {
                    it.version > lastSeenCoverArtVersion
                }
                if (missed.isEmpty()) {
                    return@collect
                }
                // View/adapter gone: leave lastSeen behind so
                // the restarted collector replays this union.
                val pager = _binding?.viewPager ?: return@collect
                val adapter = pager.adapter as? AlbumCoverPagerAdapter
                    ?: return@collect
                lastSeenCoverArtVersion = missed.maxOf { it.version }
                val songIds = missed.flatMap { it.songIds }.toSet()
                val albumIds = missed.flatMap { it.albumIds }.toSet()
                // Editing some other song/album must not blink
                // this pager (the cache eviction already covers
                // its next bind).
                if (!adapter.hasAnySong(songIds, albumIds)) {
                    return@collect
                }
                adapter.refreshAllCovers()
                val position = if (currentPosition >= 0) {
                    currentPosition
                } else {
                    pager.currentItem
                }
                // Only re-request the palette when the current
                // song's art changed; an edited neighbour page
                // reloading must not re-run scheme generation
                // (and its reveal) for the unchanged current.
                val currentSong = playerViewModel.queue.getOrNull(position)
                if (currentSong != null &&
                    (currentSong.id in songIds ||
                        (currentSong.albumId != -1L &&
                            currentSong.albumId in albumIds))
                ) {
                    requestColor(position)
                }
            }
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        // Preference callbacks can arrive after the view is gone
        // (unregister races a commit on another thread): never touch
        // binding!! or a stale currentPosition from here.
        if (_binding == null) return
        if (Preferences.getNowPlayingColorSchemeKey(nps) == key) {
            if (currentPosition >= 0) {
                requestColor(currentPosition)
            }
        } else when (key) {
            SWIPE_ON_COVER -> {
                viewPager.setAllowSwiping(Preferences.swipeOnCover)
            }

            Preferences.getNowPlayingTransitionKey(nps), CAROUSEL_EFFECT -> {
                applyCurrentTransition()
            }
        }
    }

    override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}
    override fun onPageScrollStateChanged(state: Int) {
        pagerScrollState = state
        if (state == ViewPager.SCROLL_STATE_DRAGGING &&
            pendingCoverMoveTarget != -1
        ) {
            pendingCoverMoveDragged = true
        }
        if (state != ViewPager.SCROLL_STATE_IDLE) return
        // A queue change (shuffle toggle / reorder) that landed
        // while dragging/settling kept the suppress flags set
        // instead of clearing them mid-scroll; now that the
        // pager is idle, jump straight to the current page —
        // never slide — and release the flags. A held cover
        // move whose target is still current settles the same
        // way (the user grabbed the pager during its recheck).
        val pager = _binding?.viewPager ?: return
        val adapter = pager.adapter as? AlbumCoverPagerAdapter ?: return
        val target = playerViewModel.position.current
        if (target !in 0 until adapter.count ||
            !adapter.hasSameSongs(playerViewModel.queue)
        ) {
            return
        }
        if (!suppressPositionAnimation && !applyingQueueUpdate &&
            !(pendingCoverMoveDragged && pendingCoverMoveTarget == target)
        ) {
            return
        }
        pendingCoverMoveToken++
        pendingCoverMoveTarget = -1
        pendingCoverMoveDragged = false
        suppressPositionAnimation = false
        applyingQueueUpdate = false
        lastCoverTransitionCount = playerViewModel.genuineTransitionCount
        if (pager.currentItem != target) {
            pager.setCurrentItemProgrammatically(target, false)
        }
        programmaticSelectionDepth++
        try {
            onPageSelected(target)
        } finally {
            programmaticSelectionDepth--
        }
    }
    override fun onPageSelected(position: Int) {
        currentPosition = position
        val current = playerViewModel.position.current
        if (position == current) {
            requestColor(position)
            return
        }
        // Not the current page. Seek only for a genuine user swipe:
        // a programmatic move (queue reorder / shuffle toggle
        // settling the pager on the current song's new position,
        // position emission, snap-back), a selection dispatched
        // while a queue update is being applied, an invalid current
        // position, or a stale adapter that still holds the
        // previous queue order must never seek — each of those
        // changed or restarted the song on shuffle toggle. The
        // queue/position collectors settle the pager on the
        // current page; just drop the selection here.
        val adapter = _binding?.viewPager?.adapter as? AlbumCoverPagerAdapter
        if (programmaticSelectionDepth > 0 || applyingQueueUpdate ||
            current < 0 || adapter == null ||
            !adapter.hasSameSongs(playerViewModel.queue)
        ) {
            return
        }
        if (!playerViewModel.playSongAt(position)) {
            // Swipe to another cover while buffering/idle/ended (or
            // with no controller): playback stays on the current
            // song, so the target song's scheme must not apply —
            // and the pager must snap back now instead of sitting
            // on the wrong cover until a later position emission
            // snaps it back and reveals the current song again.
            // The snap-back re-selects the current page, which
            // re-requests its (already applied) scheme: deduped,
            // no reveal.
            val pager = _binding?.viewPager
            if (pager != null && current < (pager.adapter?.count ?: 0)) {
                pager.post {
                    if (_binding?.viewPager === pager &&
                        pager.currentItem == position
                    ) {
                        pager.setCurrentItemProgrammatically(current, true)
                    }
                }
            }
            return
        }
        requestColor(position)
    }

    override fun onDestroyView() {
        if (isLyricsViewVisible) {
            activity?.keepScreenOn(false)
        }
        pendingLyricsVisible = null
        gesturesController?.release()
        gesturesController = null
        // Invalidate any palette still in flight and drop the
        // callback: a late color must not reach a detached parent
        // fragment (requireContext crash) or tag a stale song.
        colorRequestToken++
        callbacks = null
        currentPosition = -1
        suppressPositionAnimation = false
        lastCoverTransitionCount = -1L
        pendingCoverMoveToken++
        pendingCoverMoveTarget = -1
        pagerScrollState = ViewPager.SCROLL_STATE_IDLE
        programmaticSelectionDepth = 0
        applyingQueueUpdate = false
        _binding?.viewPager?.let { pager ->
            pager.adapter = null
            pager.setOnTouchListener(null)
            pager.removeOnPageChangeListener(this)
        }
        navController?.removeOnDestinationChangedListener(this)
        navController = null
        Preferences.unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroyView()
        _binding = null
    }

    fun toggleLyrics() {
        if (_binding == null) return
        if (isAnimatingLyrics) {
            // Queue the toggle instead of dropping it.
            pendingLyricsVisible = !(pendingLyricsVisible ?: isShowLyricsOnCover)
            pendingLyricsPermanent = true
            return
        }
        if (isShowLyricsOnCover) {
            hideLyrics(true)
        } else {
            showLyrics(true)
        }
    }

    private fun applyPendingLyrics() {
        val visible = pendingLyricsVisible ?: return
        pendingLyricsVisible = null
        if (visible) {
            showLyrics(true)
        } else {
            hideLyrics(pendingLyricsPermanent)
        }
        pendingLyricsPermanent = false
    }

    fun showLyrics(isForced: Boolean = false) {
        if (_binding == null || !isAllowedToLoadLyrics ||
            (!isShowLyricsOnCover && !isForced)
        )
            return
        if (isAnimatingLyrics) {
            pendingLyricsVisible = true
            return
        }

        isAnimatingLyrics = true

        val animatorSet = AnimatorSet()
        animatorSet.playTogether(
            ObjectAnimator.ofFloat(binding.coverLyricsFragment, View.ALPHA, 1f),
            ObjectAnimator.ofFloat(binding.viewPager, View.ALPHA, 0f)
        )
        animatorSet.duration = BOOMING_ANIM_TIME
        animatorSet.doOnEnd {
            _binding?.viewPager?.isInvisible = true
            isAnimatingLyrics = false
            it.removeAllListeners()
            applyPendingLyrics()
        }
        animatorSet.doOnStart {
            coverLyricsFragment?.let { fragment ->
                activity?.keepScreenOn(playerViewModel.isPlaying)
                if (isVisible) {
                    childFragmentManager.beginTransaction()
                        .setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
                        .commitAllowingStateLoss()
                }
            }
            isShowLyricsOnCover = true
            _binding?.coverLyricsFragment?.isVisible = true
        }
        callbacks?.onLyricsVisibilityChange(animatorSet, true)
        animatorSet.start()
    }

    fun hideLyrics(isPermanent: Boolean = false) {
        if (_binding == null || !isShowLyricsOnCover) return
        if (isAnimatingLyrics) {
            // Collapse during the show animation dropped this hide
            // and left lyrics up over the mini player.
            pendingLyricsVisible = false
            pendingLyricsPermanent = isPermanent
            return
        }

        isAnimatingLyrics = true

        val animatorSet = AnimatorSet()
        animatorSet.playTogether(
            ObjectAnimator.ofFloat(binding.coverLyricsFragment, View.ALPHA, 0f),
            ObjectAnimator.ofFloat(binding.viewPager, View.ALPHA, 1f)
        )
        animatorSet.duration = BOOMING_ANIM_TIME
        animatorSet.doOnStart {
            _binding?.viewPager?.isInvisible = false
        }
        animatorSet.doOnEnd {
            coverLyricsFragment?.let { fragment ->
                activity?.keepScreenOn(false)
                if (isVisible) {
                    childFragmentManager.beginTransaction()
                        .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                        .commitAllowingStateLoss()
                }
            }
            if (isPermanent) {
                isShowLyricsOnCover = false
            }
            _binding?.coverLyricsFragment?.isVisible = false
            isAnimatingLyrics = false
            it.removeAllListeners()
            applyPendingLyrics()
        }
        callbacks?.onLyricsVisibilityChange(animatorSet, false)
        animatorSet.start()
    }

    private fun requestColor(position: Int) {
        val pager = _binding?.viewPager ?: return
        val adapter = pager.adapter as? AlbumCoverPagerAdapter ?: return
        // Bounds-validate against both the queue and the adapter:
        // they can briefly disagree while a queue replace is in
        // flight, and an out-of-range request must not reach the
        // adapter or be tagged with whatever song lands there.
        val song = playerViewModel.queue.getOrNull(position) ?: return
        if (position !in 0 until adapter.count) return
        // The adapter can still hold the previous queue (song
        // changed in the background, style/color-mode switch
        // re-requests before the queue collector rebuilds it):
        // its page palette belongs to the old song, and tagging it
        // with the new song's id published the wrong colors as
        // the new song's scheme. Wait for the adapter rebuild,
        // which re-requests through onPageSelected.
        // Identity, not id alone: a same-id entry from another
        // volume/path is a different file, and its page palette
        // must not be tagged as this song's (or vice versa).
        val identity = coverIdentityOf(song)
        if (!adapter.coverIdentityMatches(position, identity)) return
        // Capture the song identity and a request token now. The
        // palette arrives asynchronously; checking only the
        // position then would tag the old song's palette as the
        // new song after a queue replace at the same position.
        val token = ++colorRequestToken
        val songId = song.id
        val receiver = object : ColorReceiver {
            override fun onColorReady(color: PaletteColor, request: Int) {
                if (token != colorRequestToken || currentPosition != request) return
                val queuedSong = playerViewModel.queue.getOrNull(request)
                    ?: return
                if (!coverIdentitiesMatch(coverIdentityOf(queuedSong), identity)) {
                    return
                }
                val currentAdapter =
                    _binding?.viewPager?.adapter as? AlbumCoverPagerAdapter
                if (currentAdapter?.coverIdentityMatches(request, identity) != true) {
                    return
                }
                // Tag the scheme with the structural timeline index, not
                // the visual position: toggling shuffle moves the current
                // song's visual position but keeps its index, and the
                // enhanced reveal must not run for a shuffle toggle.
                val queueIndex = playerViewModel.position.getIndexForPosition(request)
                callbacks?.onColorChanged(color, songId, queueIndex)
            }
        }
        adapter.receiveColor(receiver, position)
    }

    internal fun setCallbacks(callbacks: Callbacks?) {
        this.callbacks = callbacks
    }

    interface Callbacks {
        fun onColorChanged(color: PaletteColor, songId: Long, queueIndex: Int)
        fun onLyricsVisibilityChange(animatorSet: AnimatorSet, lyricsVisible: Boolean)
    }

    companion object {
        const val TAG = "PlayerAlbumCoverFragment"

        // How long an adjacent cover move with no genuine
        // transition counted yet waits before deciding between
        // sliding (genuine next/previous whose controller
        // callback lagged the position emission) and jumping
        // (shuffle toggle / reorder race).
        private const val COVER_MOVE_RECHECK_MS = 50L
    }
}

class AlbumCoverPagerAdapter(fm: FragmentManager, private var dataSet: List<Song>) :
    CustomFragmentStatePagerAdapter(fm) {

    private var currentPaletteReceiver: ColorReceiver? = null
    private var currentColorReceiverPosition = -1

    // Fragment -> new position, only populated while updateData's
    // notifyDataSetChanged is running (ViewPager queries
    // getItemPosition synchronously from there).
    private var remappedPositions: Map<Fragment, Int> = emptyMap()
    private var isRemapping = false

    fun hasSameSongs(songs: List<Song>): Boolean =
        dataSet.size == songs.size &&
            dataSet.indices.all {
                coverIdentitiesMatch(
                    coverIdentityOf(dataSet[it]),
                    coverIdentityOf(songs[it])
                )
            }

    /** Both positions hold the same file (identity, not id alone). */
    fun hasSameCoverIdentity(first: Int, second: Int): Boolean {
        val firstSong = dataSet.getOrNull(first) ?: return false
        val secondSong = dataSet.getOrNull(second) ?: return false
        return coverIdentitiesMatch(
            coverIdentityOf(firstSong), coverIdentityOf(secondSong)
        )
    }

    // Internal: CoverSongIdentity is internal, so a public
    // function exposing it does not compile
    // (EXPOSED_PARAMETER_TYPE). Callers are in this module.
    internal fun coverIdentityMatches(
        position: Int,
        identity: CoverSongIdentity
    ): Boolean =
        dataSet.getOrNull(position)?.let {
            coverIdentitiesMatch(coverIdentityOf(it), identity)
        } == true

    /**
     * Same entries with the same displayed metadata. A metadata edit
     * (title/album/art) keeps the id order, so [hasSameSongs] alone
     * left the old cover/title up until the next queue change.
     */
    fun hasSameMetadata(songs: List<Song>): Boolean =
        dataSet.size == songs.size &&
            dataSet.indices.all {
                val old = dataSet[it]
                val new = songs[it]
                old.title == new.title &&
                    old.albumId == new.albumId &&
                    old.albumName == new.albumName &&
                    old.artistName == new.artistName &&
                    old.rawDateModified == new.rawDateModified
            }

    /**
     * Force every instantiated page to reload its cover. Used
     * after a tag edit changed the art in place: the dataset
     * songs are unchanged (same id/dateModified), so
     * [updateData]'s metadata check would skip the reload.
     * Non-instantiated pages load fresh when created.
     */
    fun hasAnySong(songIds: Set<Long>, albumIds: Set<Long>): Boolean =
        dataSet.any {
            it.id in songIds || it.albumId in albumIds
        }

    fun refreshAllCovers() {
        for (position in dataSet.indices) {
            (getFragment(position) as? ImageFragment)
                ?.forceRefreshCover()
        }
    }

    /**
     * Applies a reordered/replaced queue in place, moving existing
     * page fragments to their songs' new positions so the visible
     * cover is never destroyed and recreated (the shuffle-toggle
     * blink). Songs are matched by cover identity (id + data +
     * volume), duplicates by occurrence order — duplicate covers
     * are identical, and the caller jumps to the exact current
     * position afterwards. A same-id entry from another
     * volume/path does not inherit the old page: it is destroyed
     * and recreated with its own artwork instead of keeping the
     * previous file's cover.
     */
    fun updateData(newDataSet: List<Song>) {
        // Map-based matching: scanning the unused set per old entry
        // was O(n^2) on the main thread and froze shuffle/reorder
        // with a 5-10k queue. Duplicates still match by occurrence
        // order via a per-identity queue of new positions.
        // Exact identity only. Entries with a missing path are
        // never matched by id alone: unknown identity cannot
        // prove same file, so their page is recreated instead
        // of inheriting a same-id different file's artwork.
        val newPositionsByIdentity =
            HashMap<CoverSongIdentity, ArrayDeque<Int>>()
        newDataSet.forEachIndexed { newPosition, song ->
            val identity = coverIdentityOf(song)
            if (identity.data.isNotEmpty()) {
                newPositionsByIdentity.getOrPut(identity) {
                    ArrayDeque()
                }.addLast(newPosition)
            }
        }
        val oldToNew = HashMap<Int, Int>()
        dataSet.forEachIndexed { oldPosition, song ->
            val identity = coverIdentityOf(song)
            if (identity.data.isEmpty()) return@forEachIndexed
            val candidates = newPositionsByIdentity[identity]
            if (!candidates.isNullOrEmpty()) {
                oldToNew[oldPosition] = candidates.removeFirst()
            }
        }
        // A pending palette receiver was registered for a position
        // in the old order; it no longer means that song.
        currentPaletteReceiver = null
        currentColorReceiverPosition = -1
        // Existing pages keep their fragment (and its loaded cover);
        // refresh any whose song metadata changed in place.
        oldToNew.forEach { (oldPosition, newPosition) ->
            (getFragment(oldPosition) as? ImageFragment)
                ?.refreshSong(newDataSet[newPosition])
        }
        remappedPositions = remapFragments(oldToNew, newDataSet.size)
        dataSet = newDataSet
        isRemapping = true
        try {
            notifyDataSetChanged()
        } finally {
            isRemapping = false
            remappedPositions = emptyMap()
        }
    }

    override fun getItemPosition(`object`: Any): Int {
        // Outside an updateData remap there is no position mapping
        // to report: answering POSITION_NONE for every page (the
        // old behaviour once the map was cleared) made any stray
        // notifyDataSetChanged destroy every cover page.
        if (!isRemapping) return POSITION_UNCHANGED
        val fragment = `object` as? Fragment ?: return POSITION_NONE
        return remappedPositions[fragment] ?: POSITION_NONE
    }

    override fun getItem(position: Int): Fragment {
        // The pager can ask for a page past the end while a queue
        // shrink/replace is settling; never index blindly.
        return ImageFragment.newInstance(
            dataSet.getOrNull(position) ?: Song.emptySong
        )
    }

    override fun getCount(): Int {
        return dataSet.size
    }

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val o = super.instantiateItem(container, position)
        if (currentPaletteReceiver != null && currentColorReceiverPosition == position) {
            receiveColor(currentPaletteReceiver!!, currentColorReceiverPosition)
        }
        return o
    }

    /**
     * Only the latest passed [ImageFragment.ColorReceiver] is guaranteed to receive a response
     */
    fun receiveColor(paletteReceiver: ColorReceiver, position: Int) {
        if (position !in dataSet.indices) return
        val fragment = getFragment(position) as? ImageFragment
        if (fragment != null) {
            currentPaletteReceiver = null
            currentColorReceiverPosition = -1
            fragment.receivePalette(paletteReceiver, position)
        } else {
            currentPaletteReceiver = paletteReceiver
            currentColorReceiverPosition = position
        }
    }
}