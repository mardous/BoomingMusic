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

package com.mardous.booming.ui.component.base

import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.GestureDetector.SimpleOnGestureListener
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.animation.doOnEnd
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.get
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.size
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.commit
import androidx.media3.session.MediaController
import androidx.navigation.findNavController
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.PreferenceManager
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetBehavior.BottomSheetCallback
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_DRAGGING
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_SETTLING
import com.google.android.material.bottomsheet.BottomSheetBehavior.from
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
import com.mardous.booming.MediaControllerOwner
import com.mardous.booming.R
import com.mardous.booming.core.model.CategoryInfo
import com.mardous.booming.core.model.player.PlayerColorSchemeMode
import com.mardous.booming.core.model.LibraryMargin
import com.mardous.booming.core.model.action.QueueClearingBehavior
import com.mardous.booming.core.model.theme.NowPlayingScreen
import com.mardous.booming.core.storage.StorageAccessManager
import com.mardous.booming.core.storage.StoragePurpose
import com.mardous.booming.data.model.search.SearchQuery
import com.mardous.booming.databinding.SlidingMusicPanelLayoutBinding
import com.mardous.booming.extensions.applyWindowInsets
import com.mardous.booming.extensions.currentFragment
import com.mardous.booming.extensions.dip
import com.mardous.booming.extensions.getBottomInsets
import com.mardous.booming.extensions.hideSoftKeyboard
import com.mardous.booming.extensions.isLandscape
import com.mardous.booming.extensions.launchAndRepeatWithViewLifecycle
import com.mardous.booming.extensions.resources.hide
import com.mardous.booming.extensions.resolveColor
import com.mardous.booming.extensions.resources.cancelPeekHeightAnimation
import com.mardous.booming.extensions.resources.peekHeightAnimate
import com.mardous.booming.extensions.resources.show
import com.mardous.booming.extensions.whichFragment
import com.mardous.booming.ui.IBackConsumer
import com.mardous.booming.ui.screen.library.LibraryViewModel
import com.mardous.booming.ui.screen.library.search.SearchFragment
import com.mardous.booming.ui.screen.lyrics.LyricsViewModel
import com.mardous.booming.ui.screen.onboard.OnboardActivity
import com.mardous.booming.ui.screen.onboard.OnboardParams
import com.mardous.booming.ui.screen.other.MiniPlayerFragment
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.ui.screen.player.styles.defaultstyle.DefaultPlayerFragment
import com.mardous.booming.ui.screen.player.styles.expressivestyle.ExpressivePlayerFragment
import com.mardous.booming.ui.screen.player.styles.fullcoverstyle.FullCoverPlayerFragment
import com.mardous.booming.ui.screen.player.styles.gradientstyle.GradientPlayerFragment
import com.mardous.booming.ui.screen.player.styles.m3style.M3PlayerFragment
import com.mardous.booming.ui.screen.player.styles.peekplayerstyle.PeekPlayerFragment
import com.mardous.booming.ui.screen.player.styles.plainstyle.PlainPlayerFragment
import com.mardous.booming.util.ADAPTIVE_CONTROLS
import com.mardous.booming.util.ADD_EXTRA_CONTROLS
import com.mardous.booming.util.CAROUSEL_EFFECT
import com.mardous.booming.util.CIRCLE_PLAY_BUTTON
import com.mardous.booming.util.ENABLE_ROTATION_LOCK
import com.mardous.booming.util.FOLDER_ART_PROMPT_SHOWN
import com.mardous.booming.util.HOLD_TAB_TO_SEARCH
import com.mardous.booming.util.LIBRARY_CATEGORIES
import com.mardous.booming.util.NOW_PLAYING_IMAGE_CORNER_RADIUS
import com.mardous.booming.util.NOW_PLAYING_SCREEN
import com.mardous.booming.util.NOW_PLAYING_SMALL_IMAGE
import com.mardous.booming.util.ONBOARD_SHOWN
import com.mardous.booming.util.PLAYER_BLUR_RADIUS
import com.mardous.booming.util.Preferences
import com.mardous.booming.util.PROGRESS_BAR_STYLE
import com.mardous.booming.util.SWIPE_DOWN_TO_DISMISS
import com.mardous.booming.util.TAB_TITLES_MODE
import com.mardous.booming.util.USE_FOLDER_ART
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

/**
 * @author Christians M. A. (mardous)
 */
abstract class AbsSlidingMusicPanelActivity : AbsBaseActivity(),
    MediaController.Listener, SharedPreferences.OnSharedPreferenceChangeListener {

    protected lateinit var binding: SlidingMusicPanelLayoutBinding

    protected val mediaControllerOwner by lazy { MediaControllerOwner(this, this) }

    override val managesSystemBarAppearance: Boolean
        get() = true

    protected val libraryViewModel: LibraryViewModel by viewModel()
    protected val playerViewModel: PlayerViewModel by viewModel()
    protected val lyricsViewModel: LyricsViewModel by viewModel()

    private val sam: StorageAccessManager by inject()

    private lateinit var bottomSheetBehavior: BottomSheetBehavior<FrameLayout>
    private lateinit var nowPlayingScreen: NowPlayingScreen

    private var miniPlayerFragment: MiniPlayerFragment? = null
    private var windowInsets: WindowInsetsCompat? = null

    var isInOneTabMode: Boolean = false

    val navigationView: NavigationBarView
        get() = binding.navigationView
    val slidingPanel: FrameLayout
        get() = binding.sheetView

    override fun libraryNavigationBarColor(): Int {
        // The bottom navigation view extends into the navigation bar
        // area, so outside the player the icons sit on its
        // surfaceContainer background, not the library surface. In
        // landscape (rail) or with the bottom nav hidden, the library
        // surface is what shows behind the bar. Called from the base
        // onCreate before binding exists, hence the guard.
        return if (::binding.isInitialized &&
            navigationView is BottomNavigationView &&
            navigationView.isVisible
        ) {
            resolveColor(com.google.android.material.R.attr.colorSurfaceContainer)
        } else {
            super.libraryNavigationBarColor()
        }
    }

    private var playerFragment: AbsPlayerFragment? = null
    private var paletteColor: Int = 0
    // False until a real scheme arrives. The initial scheme is
    // Unspecified (transparent surface) and paletteColor starts at 0;
    // treating either as a color flipped the icons to white on first
    // expand/restore before the first real scheme landed.
    private var hasPaletteColor: Boolean = false
    private var schemeMode: PlayerColorSchemeMode? = null
    // Pending flips only fire while resumed; in the background they
    // stay pending and are rescheduled on resume instead of flipping
    // the bars of a window nobody is looking at.
    private var activityResumed: Boolean = false
    private var activityStarted: Boolean = false
    private var lastSlideOffset: Float = 0f
    private var statusBarHeightFallback: Int = 0
    private val sheetLocationOnScreen = IntArray(2)
    private val systemBarHandler = Handler(Looper.getMainLooper())
    private var pendingLightStatusBar: Runnable? = null
    private var pendingLightNavigationBar: Runnable? = null
    // Target appearance and due time of a bar flip waiting for a reveal
    // to reach the bar. Kept across panel collapse/expand so expanding
    // mid-reveal reschedules the remaining wait instead of flipping
    // the icons immediately.
    private var pendingStatusBarLight: Boolean? = null
    private var pendingNavigationBarLight: Boolean? = null
    private var pendingStatusBarFlipAtMs: Long = 0L
    private var pendingNavigationBarFlipAtMs: Long = 0L
    // Re-enabling the status bar contrast scrim is delayed until the
    // bar icons have settled into their library appearance. Turning
    // it on in the same moment as the icon flip made the system draw
    // a light scrim strip behind both bars (the icons were still in
    // their player appearance over the dark library) that then faded
    // out over ~300ms — the blink seen when swiping the player down.
    private var pendingScrimRestore: Runnable? = null
    // Whether the slide-driven library appearance has been applied to
    // each bar, so onSlide only flips icons on threshold crossings.
    private var statusBarsShowingLibrary = false
    private var navigationBarsShowingLibrary = false
    // Focused view before the panel expanded, restored on collapse
    // so keyboard/TalkBack focus does not fall back to the top of
    // the library.
    private var focusBeforeExpand: View? = null
    // Fallback re-sync when a scheme for a new color mode never
    // arrives (generation failure): without it the bars stayed in
    // the library appearance over the expanded player.
    private var pendingSchemeSyncFallback: Runnable? = null
    // Cached library navigation-bar color for the slide callback,
    // which resolved the theme attribute on every slide event.
    private var cachedLibraryNavColor: Int? = null
    private var cachedLibraryNavColorKey: Boolean? = null

    var panelState: Int
        get() = bottomSheetBehavior.state
        set(value) { bottomSheetBehavior.state = value }
    private var panelStateBefore: Int? = null
    private var panelStateCurrent: Int? = null
    val isBottomNavVisible: Boolean
        get() = navigationView.isVisible && navigationView is BottomNavigationView

    val isBottomSheetHidden: Boolean
        get() = panelState == STATE_COLLAPSED && bottomSheetBehavior.peekHeight == 0

    /**
     * Set while a destination is holding the sheet down.
     * Queue changes must not slide the mini player back in until the next destination.
     */
    private var isHiddenByDestination = false

    private val onBackPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (handleBackPress()) {
                return
            }
            val navHostFragment = whichFragment<NavHostFragment>(R.id.fragment_container)
            val currentFragment = navHostFragment.currentFragment()
            if (currentFragment is IBackConsumer && currentFragment.handleBackPress()) {
                return
            }
            if (!navHostFragment.navController.navigateUp()) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchOnboardIfNecessary()
        binding = SlidingMusicPanelLayoutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.sheetView) { view, insets ->
            insets.also {
                windowInsets = it
                // The status bar height may only become known here;
                // re-check whether the sheet actually covers it. The
                // navigation bar is re-synced too: an insets change
                // (rotation, multi-window, keyboard) can move which
                // surface sits behind it. Both syncs are idempotent,
                // so the repeated dispatches of a keyboard animation
                // cannot flip the icons back and forth.
                syncStatusBarWithPanelCoverage(view)
                syncNavigationBarWithPanelState(view)
            }
        }

        chooseFragmentForTheme()
        setupNavigationView()
        setupSlidingUpPanel()
        setupBottomSheet()

        launchAndRepeatWithViewLifecycle {
            playerViewModel.colorSchemeFlow.collect { scheme ->
                // The initial Unspecified scheme has a transparent
                // surface; it is not a palette and must not flip the
                // icons (transparent read as black = white icons).
                if (android.graphics.Color.alpha(scheme.surfaceColor) == 0) {
                    return@collect
                }
                paletteColor = scheme.surfaceColor
                hasPaletteColor = true
                schemeMode = scheme.mode
                // Every scheme is reported by the player fragment via
                // onEnhancedSchemeApplied, which knows whether a
                // circular reveal actually started or the surface is
                // crossfading (non-enhanced modes included). Only
                // then is the bar icon flip delayed to sync with the
                // surface; flipping here on the palette change put
                // non-enhanced icons ahead of their crossfade, in a
                // low-contrast window. The stored pending appearance
                // (not this palette) drives a flip that comes due
                // before the fragment's report, so this collector
                // running first cannot flip the icons ahead of the
                // reveal. The report carries the mode too and stores
                // it with the palette, so whichever of the two runs
                // first, palette and mode are never a mismatched
                // pair (Peek's bar colors key off the mode).
                Unit
            }
        }

        launchAndRepeatWithViewLifecycle {
            playerViewModel.queueFlow.collect { queue ->
                if (queue.isEmpty()) {
                    // No queue, no palette: a pending reveal flip
                    // for the removed song must not fire later, and
                    // the next expand must not reuse its colors.
                    cancelPendingSystemBarAppearance()
                    hasPaletteColor = false
                    schemeMode = null
                }
                if (!isHiddenByDestination) {
                    hideBottomSheet(queue.isEmpty())
                }
            }
        }

        launchAndRepeatWithViewLifecycle {
            playerViewModel.currentSongFlow.collect { currentSong ->
                lyricsViewModel.updateSong(currentSong)
            }
        }

        launchAndRepeatWithViewLifecycle {
            mediaControllerOwner.isConnected.collect { event ->
                val isConnected = event.getContentIfNotConsumed()
                if (isConnected == true) {
                    mediaControllerOwner.get()?.let { onConnected(it) }
                }
            }
        }

        mediaControllerOwner.attachTo(this)
        onBackPressedDispatcher.addCallback(this, onBackPressedCallback)
    }

    protected open fun onConnected(controller: MediaController) {
        mediaControllerOwner.addPlayerListener(playerViewModel, lifecycle)
        playerViewModel.setMediaController(controller)
    }

    override fun onDisconnected(controller: MediaController) {
        playerViewModel.setMediaController(null)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // Saved-hidden alone must not re-hide the sheet when the
        // restored destination is not holding it down (rotation in
        // the first frame of the About -> Settings return): that
        // cancelled the restore and left the mini player down
        // until the next queue emission.
        if (playerViewModel.queue.isEmpty() ||
            (savedInstanceState.getBoolean(BOTTOM_SHEET_HIDDEN) && isHiddenByDestination)
        ) {
            hideBottomSheet(true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(BOTTOM_SHEET_HIDDEN, isBottomSheetHidden)
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
    }

    override fun onStop() {
        activityStarted = false
        super.onStop()
    }

    // Pending flips may fire while the window is visible even if
    // not resumed (split-screen/freeform focus in the other
    // window); in the background (stopped) they stay pending.
    private fun systemBarsVisible(): Boolean =
        activityResumed || (activityStarted && isInMultiWindowMode)

    override fun onResume() {
        super.onResume()
        activityResumed = true
        Preferences.registerOnSharedPreferenceChangeListener(this)
        if (!::bottomSheetBehavior.isInitialized ||
            !::nowPlayingScreen.isInitialized
        ) {
            return
        }
        // Preference changes made while paused (e.g. in a separate
        // settings activity) are never delivered to the listener,
        // which is unregistered in onPause. Re-read the two that
        // drive the bars so a style or color-mode switch made in the
        // background is applied now instead of leaving the old
        // fragment, a stale pending flip, or unsynced icons behind.
        if (Preferences.nowPlayingScreen != nowPlayingScreen) {
            chooseFragmentForTheme()
            slidingPanel.updateLayoutParams<ViewGroup.LayoutParams> {
                height = if (nowPlayingScreen != NowPlayingScreen.Peek) {
                    ViewGroup.LayoutParams.MATCH_PARENT
                } else {
                    ViewGroup.LayoutParams.WRAP_CONTENT
                }
            }
            miniPlayerFragment?.setupButtonStyle()
            resyncBarsAfterPlayerFragmentChange()
        }
        if (!Preferences.getNowPlayingColorSchemeMode(nowPlayingScreen).isEnhanced &&
            (pendingStatusBarLight != null || pendingNavigationBarLight != null)
        ) {
            // Switched away from an enhanced mode while paused: the
            // reveal the pending flip was syncing to is gone.
            cancelPendingSystemBarAppearance()
        }
        if (schemeMode != null &&
            schemeMode != Preferences.getNowPlayingColorSchemeMode(nowPlayingScreen) &&
            (pendingStatusBarLight != null || pendingNavigationBarLight != null)
        ) {
            // Mode changed while paused (including Peek style
            // switches): the pending flip's target/due time belong
            // to the old mode. Drop it; the new scheme's report
            // re-syncs, with the syncExpanded fallback if it never
            // arrives.
            cancelPendingSystemBarAppearance()
        }
        // Mini player style/extra-controls may have changed while
        // paused; its own resume only re-reads the progress style.
        if (miniPlayerFragment?.view != null) {
            miniPlayerFragment?.setupButtonStyle()
            miniPlayerFragment?.setupExtraControls()
        }
        // Assert the icon appearance, not just the scrim: the system
        // may have reset the flags while the activity was away.
        reassertSystemBarAppearance()
        when (bottomSheetBehavior.state) {
            STATE_EXPANDED -> {
                setMiniPlayerAlphaProgress(1f)
                syncExpandedPlayerBars()
            }
            STATE_COLLAPSED, STATE_HIDDEN -> {
                statusBarsShowingLibrary = true
                navigationBarsShowingLibrary = true
                setLightStatusBar(libraryLightStatusBar())
                setLightNavigationBar(libraryLightNavigationBar())
                // A pending delayed restore means the icons only just
                // flipped; let it fire instead of forcing the scrim
                // back on before they have settled.
                if (pendingScrimRestore == null) {
                    scheduleScrimRestore()
                }
            }
            else -> {
                // Dragging/settling across a pause: re-derive both
                // bars from the sheet position instead of leaving
                // whatever appearance they had before.
                updateSystemBarsForSlide(binding.sheetView, estimatedSlideOffset())
            }
        }
    }

    override fun onPause() {
        super.onPause()
        activityResumed = false
        Preferences.unregisterOnSharedPreferenceChangeListener(this)
        // Keep the pending flip targets, but do not let their
        // runnables fire in the background; onResume reschedules
        // whatever is still pending. The scrim restore is likewise
        // re-derived on resume. In multi-window the window is
        // still visible while paused, so flips keep running.
        if (!systemBarsVisible()) {
            cancelPendingSystemBarRunnables()
            cancelPendingScrimRestore()
        }
    }

    override fun onDestroy() {
        pendingSchemeSyncFallback?.let {
            systemBarHandler.removeCallbacks(it)
        }
        pendingSchemeSyncFallback = null
        focusBeforeExpand = null
        cancelPendingScrimRestore()
        cancelPendingSystemBarAppearance()
        super.onDestroy()
        // onCreate can fail before binding/behavior exist; the
        // lateinit accesses below would then crash secondarily.
        if (::binding.isInitialized) {
            clearNavigationViewGestures()
        }
        if (::bottomSheetBehavior.isInitialized) {
            bottomSheetBehavior.removeBottomSheetCallback(bottomSheetCallback)
        }
        miniPlayerFragment = null
        playerFragment = null
    }

    private fun setupNavigationView() {
        navigationView.labelVisibilityMode = Preferences.bottomTitlesMode
        if (navigationView is NavigationRailView) {
            navigationView.applyWindowInsets(left = true, top = true)
        }
    }

    private fun setupBottomSheet() {
        bottomSheetBehavior = from(binding.sheetView)
        bottomSheetBehavior.addBottomSheetCallback(bottomSheetCallback)
        // Switching player styles changes the sheet height (Peek is
        // wrap-content, the others match the parent), which moves its
        // top edge across the status bar without any slide. Keep the
        // status icons matched to whichever surface is behind them.
        binding.sheetView.addOnLayoutChangeListener { view, _, top, _, _, _, oldTop, _, _ ->
            if (top != oldTop) {
                syncStatusBarWithPanelCoverage(view)
            }
        }
        bottomSheetBehavior.isHideable = Preferences.swipeDownToDismiss
        bottomSheetBehavior.significantVelocityThreshold = 300
        // Restored expanded (rotation): start from the expanded
        // fades instead of painting the mini player over the player
        // for the first frame.
        setMiniPlayerAlphaProgress(
            if (bottomSheetBehavior.state == STATE_EXPANDED) 1F else 0F
        )
    }

    private fun setupSlidingUpPanel() {
        binding.sheetView.viewTreeObserver.addOnGlobalLayoutListener(object :
            ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                binding.sheetView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                if (nowPlayingScreen == NowPlayingScreen.Peek) {
                    slidingPanel.updateLayoutParams<ViewGroup.LayoutParams> {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                }
                when (panelState) {
                    STATE_EXPANDED -> onPanelExpanded()
                    STATE_COLLAPSED -> onPanelCollapsed()
                    STATE_HIDDEN -> onPanelHidden()
                    else -> {
                        // Restored mid-drag/settle: sync the bars and
                        // fades to where the sheet actually is instead
                        // of leaving the initial library appearance
                        // until the settle finishes.
                        val offset = estimatedSlideOffset()
                        setMiniPlayerAlphaProgress(offset)
                        updateSystemBarsForSlide(binding.sheetView, offset)
                    }
                }
            }
        })
    }

    /**
     * @param hideBottomSheet `true` hides the sheet. `null` lets the queue decide
     */
    fun setBottomNavVisibility(
        visible: Boolean,
        animate: Boolean = false,
        hideBottomSheet: Boolean? = null,
    ) {
        isHiddenByDestination = (hideBottomSheet == true)
        val hide = hideBottomSheet ?: playerViewModel.queue.isEmpty()
        if (isInOneTabMode) {
            hideBottomSheet(hide = hide, animate = animate, isBottomNavVisible = false)
            return
        }
        val isBottomNavView = (navigationView is BottomNavigationView)
        if (visible xor navigationView.isVisible) {
            val mAnimate = animate && isBottomNavView && panelState == STATE_COLLAPSED
            if (mAnimate) {
                if (visible) {
                    navigationView.bringToFront()
                    // Re-sync once the snapshot animation lands:
                    // during it the nav view is still gone, so the
                    // immediate sync below read the library surface
                    // color instead of the nav container color.
                    navigationView.show {
                        if (::bottomSheetBehavior.isInitialized) {
                            syncNavigationBarWithPanelState(binding.sheetView)
                        }
                    }
                } else {
                    navigationView.hide {
                        if (::bottomSheetBehavior.isInitialized) {
                            syncNavigationBarWithPanelState(binding.sheetView)
                        }
                    }
                }
            } else {
                navigationView.isVisible = visible
                if (visible && isBottomNavView && panelState != STATE_EXPANDED) {
                    navigationView.bringToFront()
                }
            }
        }
        hideBottomSheet(
            hide = hide,
            animate = animate,
            isBottomNavVisible = visible && navigationView is BottomNavigationView
        )
        // Showing/hiding the bottom nav changes which color sits
        // behind the navigation bar outside the player.
        if (::bottomSheetBehavior.isInitialized) {
            syncNavigationBarWithPanelState(binding.sheetView)
        }
    }

    private fun hideBottomSheet(
        hide: Boolean,
        animate: Boolean = false,
        isBottomNavVisible: Boolean = navigationView.isVisible && navigationView is BottomNavigationView
    ) {
        val miniPlayerHeight = dip(R.dimen.mini_player_height)
        val bottomNavHeight = dip(R.dimen.bottom_nav_height)

        val bottomInsets = windowInsets.getBottomInsets(this)
        // A peek height at/above the window height breaks the
        // sheet's slide offset math (small landscape / split-screen
        // windows); clamp to the root height when it is known.
        val maxPeekHeight = binding.root.height.takeIf { it > 0 }
            ?: Int.MAX_VALUE
        val heightOfBar = (bottomInsets + miniPlayerHeight)
            .coerceAtMost(maxPeekHeight)
        val heightOfBarWithTabs = (heightOfBar + bottomNavHeight)
            .coerceAtMost(maxPeekHeight)
        if (hide) {
            // Cancel a running peek animation first: setting
            // peekHeight=0 while it ran let it raise the mini
            // sheet back up after the queue emptied.
            bottomSheetBehavior.cancelPeekHeightAnimation()
            bottomSheetBehavior.peekHeight = (-bottomInsets).coerceAtLeast(0)
            // Capture before assigning: after the assignment the
            // state reads back COLLAPSED (or SETTLING) regardless
            // of where the sheet started, so it cannot tell
            // whether a state callback will fire.
            val wasCollapsed = panelState == STATE_COLLAPSED
            panelState = STATE_COLLAPSED
            // Already collapsed means no state callback fires, so
            // take the mini player out of the touch/accessibility
            // trees here instead of leaving it live off-screen
            // (About/Queue destinations). While still settling from
            // expanded (Queue opened from the player), onSlide and
            // onPanelCollapsed own the fades instead.
            if (wasCollapsed) {
                setMiniPlayerAlphaProgress(0f)
            }
            libraryViewModel.setLibraryMargins(
                fabBottomMargin = LibraryMargin(
                    margin = if (isBottomNavVisible) bottomNavHeight else 0,
                    additionalSpace = dip(R.dimen.fab_margin_top_left_right),
                    bottomInsets = windowInsets.getBottomInsets(this)
                ),
                bottomSheetMargin = LibraryMargin(
                    margin = 0,
                    bottomInsets = windowInsets.getBottomInsets(this)
                )
            )
        } else {
            if (playerViewModel.queue.isNotEmpty()) {
                slidingPanel.elevation = 0f
                navigationView.elevation = 5f
                if (isBottomNavVisible) {
                    if (animate) {
                        bottomSheetBehavior.peekHeightAnimate(heightOfBarWithTabs)
                            .doOnEnd {
                                // Re-assert once the sheet is up: the
                                // restore below runs while peekHeight
                                // is still animating from 0.
                                if (!isHiddenByDestination &&
                                    panelState == STATE_COLLAPSED &&
                                    bottomSheetBehavior.peekHeight == heightOfBarWithTabs
                                ) {
                                    setMiniPlayerAlphaProgress(0f)
                                }
                            }
                    } else {
                        bottomSheetBehavior.cancelPeekHeightAnimation()
                        bottomSheetBehavior.peekHeight = heightOfBarWithTabs
                    }
                    libraryViewModel.setLibraryMargins(
                        fabBottomMargin = LibraryMargin(
                            margin = miniPlayerHeight + bottomNavHeight,
                            additionalSpace = dip(R.dimen.fab_margin_top_left_right),
                            bottomInsets = windowInsets.getBottomInsets(this)
                        ),
                        bottomSheetMargin = LibraryMargin(
                            margin = miniPlayerHeight,
                            bottomInsets = windowInsets.getBottomInsets(this)
                        )
                    )
                } else {
                    if (animate) {
                        bottomSheetBehavior.peekHeightAnimate(heightOfBar).doOnEnd {
                            slidingPanel.bringToFront()
                            // Same re-assert as the tab branch: the
                            // restore below runs mid-animation.
                            if (!isHiddenByDestination &&
                                panelState == STATE_COLLAPSED &&
                                bottomSheetBehavior.peekHeight == heightOfBar
                            ) {
                                setMiniPlayerAlphaProgress(0f)
                            }
                        }
                    } else {
                        bottomSheetBehavior.cancelPeekHeightAnimation()
                        bottomSheetBehavior.peekHeight = heightOfBar
                        slidingPanel.bringToFront()
                    }
                    libraryViewModel.setLibraryMargins(
                        fabBottomMargin = LibraryMargin(
                            margin = miniPlayerHeight,
                            additionalSpace = dip(R.dimen.fab_margin_top_left_right),
                            bottomInsets = windowInsets.getBottomInsets(this)
                        ),
                        bottomSheetMargin = LibraryMargin(
                            margin = miniPlayerHeight,
                            bottomInsets = windowInsets.getBottomInsets(this)
                        )
                    )
                }
                // The mini player view is taken out of the
                // accessibility/focus trees while the sheet is
                // hidden; bring it back now that it shows again.
                if (panelState == STATE_COLLAPSED) {
                    setMiniPlayerAlphaProgress(0f)
                }
            }
        }
    }

    fun collapsePanel() {
        panelState = STATE_COLLAPSED
    }

    fun expandPanel() {
        panelState = STATE_EXPANDED
    }

    fun getBottomSheetBehavior() = bottomSheetBehavior

    protected open fun onPanelCollapsed() {
        setMiniPlayerAlphaProgress(0f)
        // Restore the contrast scrim outside the player; a pending
        // reveal flip is kept (not cancelled) in case the panel is
        // expanded again before it comes due.
        restoreSystemBars(cancelPendingFlip = false)
        playerFragment?.onHide()
        releaseExpandedPanelFocus()
    }

    /**
     * Swipe-down dismiss: the panel goes straight from expanded to
     * hidden without passing through collapsed, so the scrim and bar
     * icons must be restored here too, and any pending reveal flip
     * dropped — the queue is being cleared, so it must not flip the
     * icons back to the dismissed player's colors later.
     */
    private fun onPanelHidden() {
        setMiniPlayerAlphaProgress(0f)
        restoreSystemBars(cancelPendingFlip = true)
        playerFragment?.onHide()
        releaseExpandedPanelFocus()
    }

    private fun restoreSystemBars(cancelPendingFlip: Boolean) {
        if (cancelPendingFlip) {
            cancelPendingSystemBarAppearance()
        } else {
            cancelPendingSystemBarRunnables()
        }
        // Flip the icons to the library appearance first, and only
        // bring the contrast scrim back once that flip has settled.
        // Enabling the scrim in the same moment made the system draw
        // a light strip behind the bars (player-appearance icons over
        // the library) that faded out — the swipe-down blink. With
        // the icons already matching the library, the scrim is
        // invisible when it returns.
        statusBarsShowingLibrary = true
        navigationBarsShowingLibrary = true
        setLightStatusBar(libraryLightStatusBar())
        setLightNavigationBar(libraryLightNavigationBar())
        scheduleScrimRestore()
    }

    /**
     * Brings the status contrast scrim back after the bar icons have
     * settled into their library appearance. Fires outside the player,
     * and also while the Peek sheet is expanded, since the library is
     * still behind the status bar there.
     */
    private fun scheduleScrimRestore() {
        cancelPendingScrimRestore()
        if (!systemBarsVisible()) {
            // Re-derived on resume; do not fire in the background.
            return
        }
        // Anchor the delay to when the status icons last actually
        // changed, not to this call. A collapse long after the
        // slide-driven flip (or one where the library and player
        // appearances are the same, so nothing flipped) gets the
        // scrim back immediately instead of waiting a fixed 350ms;
        // a flip that just happened still gets its full settle time,
        // which is what prevents the swipe-down blink.
        val elapsed = SystemClock.uptimeMillis() - lastLightStatusBarChangeAtMs
        val delay = (SCRIM_RESTORE_DELAY_MS - elapsed).coerceAtLeast(0L)
        if (delay == 0L) {
            applyScrimRestoreIfStillUncovered()
            return
        }
        pendingScrimRestore = Runnable {
            pendingScrimRestore = null
            applyScrimRestoreIfStillUncovered()
        }.also { systemBarHandler.postDelayed(it, delay) }
    }

    private fun applyScrimRestoreIfStillUncovered() {
        // Re-check at fire time: a quick collapse -> re-expand must
        // not get the scrim back over the player. (The covered
        // branch of the coverage sync also cancels a pending
        // restore, so this is the belt to that braces.)
        // Not while settling/dragging toward expanded with the
        // sheet already covering the bar: restoring the scrim then
        // flashed a strip over the player mid-settle.
        if (panelState == STATE_COLLAPSED || panelState == STATE_HIDDEN ||
            isStatusBarUncovered(binding.sheetView)
        ) {
            setSystemBarContrastEnforced(statusEnforced = true)
        }
    }

    private fun cancelPendingScrimRestore() {
        pendingScrimRestore?.let { systemBarHandler.removeCallbacks(it) }
        pendingScrimRestore = null
    }

    protected open fun onPanelExpanded() {
        setMiniPlayerAlphaProgress(1f)
        syncExpandedPlayerBars()
        playerFragment?.onShow()
        hideSoftKeyboard()
        takeFocusToExpandedPanel()
    }

    /**
     * Re-syncs both bars for the expanded panel, per bar: a bar with
     * a reveal flip still pending keeps waiting for the circle,
     * while the other bar flips immediately. Previously any pending
     * flip skipped the whole re-sync, leaving the other bar stuck in
     * its library appearance.
     */
    private fun syncExpandedPlayerBars() {
        // Color mode changed while paused/in settings and the new
        // scheme has not emitted yet: flipping now uses the old
        // mode's palette, then the fragment report flips again.
        // Wait for that report instead.
        if (::nowPlayingScreen.isInitialized && schemeMode != null &&
            schemeMode != Preferences.getNowPlayingColorSchemeMode(nowPlayingScreen)
        ) {
            // Wait for the new scheme's report, but not forever: if
            // generation failed and no scheme arrives, fall back to
            // the last palette instead of leaving library-appearance
            // icons over the player.
            if (pendingSchemeSyncFallback == null) {
                pendingSchemeSyncFallback = Runnable {
                    pendingSchemeSyncFallback = null
                    if (panelState == STATE_EXPANDED) {
                        schemeMode = null
                        syncExpandedPlayerBars()
                    }
                }.also { systemBarHandler.postDelayed(it, 1500L) }
            }
            return
        }
        pendingSchemeSyncFallback?.let {
            systemBarHandler.removeCallbacks(it)
        }
        pendingSchemeSyncFallback = null
        // Expanded does not always mean the player covers the status
        // bar: the Peek sheet is wrap-content and sits below it, so
        // its status icons (and scrim) stay in the library appearance
        // instead of flipping to the player appearance here and back
        // on the next drag down.
        syncStatusBarWithPanelCoverage()
        if (!isStatusBarUncovered(binding.sheetView) &&
            pendingStatusBarLight == null
        ) {
            statusBarsShowingLibrary = false
            setLightStatusBar(playerBarAppearance().first)
        }
        if (pendingNavigationBarLight == null) {
            navigationBarsShowingLibrary = false
            setLightNavigationBar(playerBarAppearance().second)
        }
        if (pendingStatusBarLight != null || pendingNavigationBarLight != null) {
            schedulePendingSystemBarAppearance()
        }
    }

    private fun takeFocusToExpandedPanel() {
        val player = binding.playerContainer
        val focused = currentFocus
        if (focused != null && focused !== player &&
            !isDescendantOf(focused, player)
        ) {
            focusBeforeExpand = focused
        }
        player.isFocusable = true
        player.isFocusableInTouchMode = true
        player.requestFocus()
    }

    private fun isDescendantOf(view: View, ancestor: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    private fun releaseExpandedPanelFocus() {
        val player = binding.playerContainer
        val hadPlayerFocus = player.hasFocus()
        if (hadPlayerFocus) {
            currentFocus?.clearFocus()
        }
        player.isFocusable = false
        player.isFocusableInTouchMode = false
        // Restore focus to where it was before expanding instead of
        // dropping it to the first focusable library view.
        val restore = focusBeforeExpand
        focusBeforeExpand = null
        if (hadPlayerFocus && restore != null &&
            restore.isAttachedToWindow && restore.isShown
        ) {
            restore.requestFocus()
        }
    }

    protected fun updateTabs() {
        clearNavigationViewGestures()
        navigationView.menu.clear()
        val currentTabs: List<CategoryInfo> = Preferences.libraryCategories
        for (tab in currentTabs) {
            if (tab.visible) {
                val menu = tab.category
                navigationView.menu.add(0, menu.id, 0, menu.titleRes)
                    .setIcon(menu.iconRes)
            }
        }
        setupNavigationViewGestures()
        if (navigationView.menu.size == 1) {
            isInOneTabMode = true
            navigationView.isVisible = false
        } else {
            isInOneTabMode = false
        }
        if (::bottomSheetBehavior.isInitialized) {
            syncNavigationBarWithPanelState(binding.sheetView)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupNavigationViewGestures() {
        if (!Preferences.holdTabToSearch)
            return

        val selectedCategories = Preferences.libraryCategories.filter { it.visible }
        for (info in selectedCategories) {
            val filterMode = SearchQuery.FilterMode.entries.firstOrNull {
                it.name == info.category.name
            }

            val gestureDetector = GestureDetector(this, object : SimpleOnGestureListener() {
                override fun onLongPress(e: MotionEvent) {
                    findNavController(R.id.fragment_container)
                        .navigate(R.id.nav_search, Bundle().apply {
                            putSerializable(SearchFragment.MODE, filterMode)
                        })
                }
            })
            navigationView.setItemOnTouchListener(info.category.id) { _: View, event: MotionEvent ->
                gestureDetector.onTouchEvent(event)
            }
        }
    }

    private fun clearNavigationViewGestures() {
        for (index in 0 until navigationView.menu.size) {
            navigationView.setItemOnTouchListener(navigationView.menu[index].itemId, null)
        }
    }

    private fun setMiniPlayerAlphaProgress(progress: Float) {
        // Negative offsets (swipe-down dismiss past collapsed) used
        // to return early, leaving stale alpha/accessibility state
        // from the last positive offset. Clamp for the fades; keep
        // the raw offset for the bar logic.
        lastSlideOffset = progress
        val progress = progress.coerceAtLeast(0f)
        val alpha = (1 - progress).coerceIn(0f, 1f)
        // Sheet hidden (queue empty / dismissed / a destination
        // holding it down): the mini player is off-screen but was
        // still VISIBLE, focusable and in the accessibility tree.
        // peekHeight == 0 alone is not hidden: returning from such
        // a destination animates peekHeight up from 0, and reading
        // that first frame as hidden set the mini player GONE for
        // good — the sheet rose empty and nothing showed it again
        // until an unrelated queue emission (Settings after About).
        // SETTLING/DRAGGING count too: hideBottomSheet assigns
        // STATE_COLLAPSED from expanded, which settles (or is
        // dragged) toward a zero peek height, and the mini
        // player must leave the trees for that whole travel,
        // not only once it lands collapsed. The peekHeight /
        // destination / queue conditions still guard the
        // peek-animating-up return described above.
        val sheetHidden = ::bottomSheetBehavior.isInitialized &&
            (bottomSheetBehavior.state == STATE_HIDDEN ||
                ((bottomSheetBehavior.state == STATE_COLLAPSED ||
                    bottomSheetBehavior.state == STATE_SETTLING ||
                    bottomSheetBehavior.state == STATE_DRAGGING) &&
                    bottomSheetBehavior.peekHeight == 0 &&
                    (isHiddenByDestination || playerViewModel.queue.isEmpty())))
        // The mini player has fully faded by a slide offset of 0.2;
        // take it out of the touch and accessibility trees then, not
        // only once the panel is fully expanded. An invisible but
        // VISIBLE mini player kept swallowing taps and screen-reader
        // focus over the player for most of the slide.
        miniPlayerFragment?.view?.let { miniPlayer ->
            miniPlayer.alpha = (1 - (progress / 0.2F)).coerceIn(0f, 1f)
            miniPlayer.isGone = progress >= 0.2F || sheetHidden
            if (miniPlayer is ViewGroup) {
                miniPlayer.descendantFocusability = if (
                    sheetHidden || progress > 0.1F
                ) {
                    ViewGroup.FOCUS_BLOCK_DESCENDANTS
                } else {
                    ViewGroup.FOCUS_BEFORE_DESCENDANTS
                }
            }
        }
        if (!resources.isLandscape) {
            // Density-independent: slide the nav by its own height
            // (500 raw px moved it too far on low-density screens
            // and not far enough on high-density ones).
            val navTravel = binding.navigationView.height.takeIf { it > 0 }
                ?: (500 * resources.displayMetrics.density).toInt()
            binding.navigationView.translationY = progress * navTravel
            binding.navigationView.alpha = alpha
        }
        // The library behind a fully expanded full-screen player
        // must leave the accessibility tree too (Peek leaves it
        // visible above the sheet, so it stays reachable there).
        // Near the fade thresholds, near-invisible controls also
        // leave the tree instead of staying focusable.
        val libraryCovered = progress >= 1f &&
            ::nowPlayingScreen.isInitialized &&
            nowPlayingScreen != NowPlayingScreen.Peek
        binding.fragmentContainer.importantForAccessibility =
            if (libraryCovered) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        // Keyboard focus too, not just accessibility: the library
        // behind the expanded player stayed tab-focusable.
        (binding.fragmentContainer as? ViewGroup)?.descendantFocusability =
            if (libraryCovered) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            }
        // In landscape the rail never fades, but the expanded sheet
        // covers it; either way, once the panel is expanded the
        // navigation view is not reachable and must not stay in the
        // accessibility tree behind the player. Its visibility flag
        // itself is left alone: the destination logic owns it.
        binding.navigationView.importantForAccessibility = if (progress >= 1f) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        (binding.navigationView as? ViewGroup)?.descendantFocusability =
            if (progress >= 1f) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            }
        // Likewise the player container: invisible (not gone, so the
        // wrap-content Peek sheet keeps its height) until it starts
        // fading in, so its controls cannot be tapped or focused
        // while transparent over the library/mini player.
        binding.playerContainer.alpha = ((progress - 0.2F) / 0.2F).coerceIn(0f, 1f)
        binding.playerContainer.isInvisible = progress <= 0.2F
        binding.playerContainer.importantForAccessibility =
            if (progress < 0.3F) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        // Near-invisible player controls during a drag hold must
        // not take keyboard focus either.
        (binding.playerContainer as? ViewGroup)?.descendantFocusability =
            if (progress < 0.35F) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            }
        miniPlayerFragment?.view?.importantForAccessibility =
            if (progress > 0.1F || sheetHidden) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
    }

    private fun cancelPendingSystemBarRunnables() {
        pendingLightStatusBar?.let { systemBarHandler.removeCallbacks(it) }
        pendingLightNavigationBar?.let { systemBarHandler.removeCallbacks(it) }
        pendingLightStatusBar = null
        pendingLightNavigationBar = null
    }

    private fun cancelPendingSystemBarAppearance() {
        cancelPendingSystemBarRunnables()
        pendingStatusBarLight = null
        pendingNavigationBarLight = null
    }

    /**
     * (Re)schedules the pending bar flips for their remaining wait.
     * Due times use [SystemClock.uptimeMillis], the same clock the
     * Handler and the reveal animator run on: with elapsedRealtime
     * (which includes deep sleep) a flip scheduled before sleep came
     * due during it and then fired a sleep-duration late relative to
     * the reveal, which had been paused the whole time.
     */
    private fun schedulePendingSystemBarAppearance() {
        cancelPendingSystemBarRunnables()
        if (!systemBarsVisible()) {
            // Keep the pending targets; onResume reschedules them.
            return
        }
        val now = SystemClock.uptimeMillis()
        pendingNavigationBarLight?.let { light ->
            val delay = (pendingNavigationBarFlipAtMs - now).coerceAtLeast(0L)
            pendingLightNavigationBar = Runnable {
                pendingLightNavigationBar = null
                // Only flip while the player actually covers the bar
                // and the window is in front of the user. Otherwise
                // keep the pending flip: expanding, resuming, or
                // sliding back over the bar reschedules it (due
                // immediately if its moment passed during a drag
                // hold), instead of it firing stale in the background.
                // Fire during a drag hold too, as long as the
                // player still covers the bar: requiring EXPANDED
                // left stale icons for the whole hold after the
                // circle had already reached the bar.
                if (systemBarsVisible() &&
                    panelState != STATE_COLLAPSED &&
                    panelState != STATE_HIDDEN &&
                    (panelState == STATE_EXPANDED ||
                        lastSlideOffset > NAVIGATION_BAR_SLIDE_THRESHOLD)
                ) {
                    pendingNavigationBarLight = null
                    navigationBarsShowingLibrary = false
                    setLightNavigationBar(light)
                }
            }.also { systemBarHandler.postDelayed(it, delay) }
        }
        pendingStatusBarLight?.let { light ->
            val delay = (pendingStatusBarFlipAtMs - now).coerceAtLeast(0L)
            pendingLightStatusBar = Runnable {
                pendingLightStatusBar = null
                if (systemBarsVisible() &&
                    panelState != STATE_COLLAPSED &&
                    panelState != STATE_HIDDEN &&
                    !isStatusBarUncovered(binding.sheetView)
                ) {
                    pendingStatusBarLight = null
                    statusBarsShowingLibrary = false
                    setLightStatusBar(light)
                }
                // If the sheet no longer covers the status bar (style
                // switched to Peek mid-reveal), keep the pending flip:
                // the library appearance stays, and covering the bar
                // again reschedules it via the coverage sync.
            }.also { systemBarHandler.postDelayed(it, delay) }
        }
    }

    /**
     * Recomputes the pending flip targets for the current player
     * style, keeping their due times. A style switch mid-collapse
     * otherwise left the old style's formula in the pending flip, so
     * expanding flipped the icons to the wrong appearance.
     */
    private fun refreshPendingBarAppearance() {
        if (pendingStatusBarLight == null && pendingNavigationBarLight == null) {
            return
        }
        val (lightStatusBar, lightNavigationBar) = playerBarAppearance()
        if (pendingStatusBarLight != null) pendingStatusBarLight = lightStatusBar
        if (pendingNavigationBarLight != null) {
            pendingNavigationBarLight = lightNavigationBar
        }
    }

    /**
     * Called by the player fragment for every real scheme.
     * [animDuration] is the surface animation's full duration
     * (0 when the surface landed instantly), and
     * [isCircularReveal] says explicitly whether that animation
     * is a circular reveal that actually started (or is still
     * running) or a plain surface crossfade — an enhanced mode
     * whose reveal was ineligible (collapsed/dragging panel,
     * stale scheme, throttled restart) crossfades, and guessing
     * from the mode flipped its navigation icons at the reveal's
     * 1/10 fraction while the old surface was still ~90% opaque
     * behind them. [animElapsed] is how much of the animation
     * has already run when a duplicate or same-song scheme is
     * reported mid-animation, so the flip stays due at the same
     * moment of the original animation instead of being pushed
     * later on every report. The surface color and [mode] are
     * passed explicitly and stored together because this can run
     * before the activity's own scheme collector updates
     * [schemeMode]: Peek's bar colors key off the mode, and a
     * new palette read against the previous mode left its icons
     * in the previous mode's colors until the next sync.
     */
    internal fun onEnhancedSchemeApplied(
        surfaceColor: Int,
        mode: PlayerColorSchemeMode,
        animDuration: Long,
        animElapsed: Long = 0L,
        isCircularReveal: Boolean = false
    ) {
        if (android.graphics.Color.alpha(surfaceColor) == 0) return
        paletteColor = surfaceColor
        hasPaletteColor = true
        schemeMode = mode
        onPaletteColorChanged(
            systemBarAnimDuration = animDuration,
            systemBarAnimElapsed = animElapsed,
            isCircularReveal = isCircularReveal
        )
    }

    private fun onPaletteColorChanged(
        systemBarAnimDuration: Long = 0L,
        systemBarAnimElapsed: Long = 0L,
        isCircularReveal: Boolean = false
    ) {
        // A newer scheme supersedes any appearance flip still waiting
        // for a previous reveal. Panel collapse/expand does not: the
        // pending flip is kept and rescheduled on expand.
        cancelPendingSystemBarAppearance()
        val (lightStatusBar, lightNavigationBar) = playerBarAppearance()
        // FullCover has no surface tint target (its mask/art tint
        // instead), so the fragment reports duration 0 and the bar
        // icons flipped instantly while the mask/art crossfaded for
        // the mode duration. Delay the flip to the middle of that
        // crossfade when the appearance actually changes.
        val effectiveDuration = if (
            systemBarAnimDuration == 0L &&
            nowPlayingScreen == NowPlayingScreen.FullCover &&
            ::bottomSheetBehavior.isInitialized &&
            panelState == STATE_EXPANDED &&
            (currentLightStatusBar != lightStatusBar ||
                currentLightNavigationBar != lightNavigationBar)
        ) {
            Preferences.getNowPlayingColorSchemeMode(nowPlayingScreen)
                .preferredAnimDuration
        } else {
            systemBarAnimDuration
        }
        if (effectiveDuration > 0L) {
            // The reveal starts at the play button, close to the
            // navigation bar and far from the status bar, and its
            // decelerate curve covers most of the distance early.
            // Flip each bar's icons roughly when the expanding
            // circle reaches it: navigation bar almost immediately,
            // status bar around halfway through the animation. The
            // pending flip is stored even while the panel is
            // collapsed, so expanding mid-reveal still waits for it.
            // Due times are anchored to the reveal's own start, not
            // to this report: a mid-reveal report (duplicate scheme)
            // passes the elapsed part so the flips stay due at the
            // same moments instead of drifting later each time. A
            // flip whose moment already passed is due immediately.
            // (Landscape puts the play button elsewhere, so the
            // fractions are approximate there; the fragment does not
            // report its position, and the portrait fractions are
            // the device-verified ones.)
            val revealStartedAtMs =
                SystemClock.uptimeMillis() - systemBarAnimElapsed
            // A crossfade is not a circle: the color behind both
            // bars blends uniformly, so both flips belong at the
            // crossfade midpoint. Using the reveal's 1/10
            // navigation fraction flipped those icons while the
            // old surface was still ~90% opaque behind them. The
            // fragment reports explicitly which one is running
            // (an enhanced mode crossfades whenever its reveal
            // was ineligible); only a real reveal keeps the
            // device-verified reveal fractions below.
            val isCrossfade = !isCircularReveal
            pendingNavigationBarLight = lightNavigationBar
            pendingNavigationBarFlipAtMs = revealStartedAtMs + when {
                isCrossfade -> effectiveDuration / 2
                resources.isLandscape -> effectiveDuration / 4
                else -> effectiveDuration / 10
            }
            pendingStatusBarLight = lightStatusBar
            pendingStatusBarFlipAtMs = revealStartedAtMs + when {
                isCrossfade -> effectiveDuration / 2
                // Landscape's shorter height lets the circle reach
                // the status bar sooner than the portrait halfway.
                resources.isLandscape -> effectiveDuration / 3
                else -> effectiveDuration / 2
            }
            schedulePendingSystemBarAppearance()
        } else if (panelState == STATE_EXPANDED) {
            // The Peek sheet does not reach the status bar, so a new
            // palette must not flip its icons to the player appearance
            // while the library is still behind them. The navigation
            // bar is covered by every style, Peek included.
            if (isStatusBarUncovered(binding.sheetView)) {
                syncStatusBarWithPanelCoverage()
            } else {
                statusBarsShowingLibrary = false
                setLightStatusBar(lightStatusBar)
                syncStatusBarWithPanelCoverage()
            }
            navigationBarsShowingLibrary = false
            setLightNavigationBar(lightNavigationBar)
        }
    }

    /**
     * Colors actually behind each bar in the expanded player, as
     * (status, navigation). Before the first real scheme there is no
     * palette, so the library colors stand in instead of black.
     */
    private fun playerBarColors(): Pair<Int, Int> {
        if (!hasPaletteColor) {
            return libraryStatusBarColor() to libraryNavigationBarColor()
        }
        return when (nowPlayingScreen) {
            // Peek's root is surfaceContainerLow in AppTheme mode,
            // not the scheme surface; the navigation bar (and the
            // status bar, for a Peek sheet tall enough to reach it)
            // sits on that root.
            NowPlayingScreen.Peek ->
                if (schemeMode == PlayerColorSchemeMode.AppTheme) {
                    val root = resolveColor(
                        com.google.android.material.R.attr.colorSurfaceContainerLow
                    )
                    root to root
                } else {
                    paletteColor to paletteColor
                }
            // FullCover's status bar is over the cover art and
            // Gradient's is over the art's top edge; neither can be
            // sampled here, so the palette surface (derived from
            // that art) is the best available proxy. It replaces
            // FullCover's old hardcoded white icons, which vanished
            // on light art with the scrim off. Gradient's navigation
            // bar is over the plain surface below the art, not a
            // darkened version of it. Blur mode's bars are over
            // blurred art while the palette is its dynamic surface;
            // same proxy limitation.
            NowPlayingScreen.Default,
            NowPlayingScreen.Plain,
            NowPlayingScreen.M3,
            NowPlayingScreen.Expressive,
            NowPlayingScreen.FullCover,
            NowPlayingScreen.Gradient -> paletteColor to paletteColor
        }
    }

    /** Light-bar appearance for the player surface, per player style. */
    private fun playerBarAppearance(): Pair<Boolean, Boolean> {
        val (statusColor, navigationColor) = playerBarColors()
        return lightBarAppearanceFor(statusColor) to
            lightBarAppearanceFor(navigationColor)
    }

    /**
     * Height of the status bar area, from the window insets when
     * known. Before the first insets dispatch (or in a window the
     * status bar does not overlay, where the inset is 0) the platform
     * dimen is the fallback, so coverage stays a geometry check
     * instead of a slide-offset guess.
     */
    private fun statusBarHeight(): Int {
        val inset = windowInsets
            ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        if (inset > 0) return inset
        if (statusBarHeightFallback == 0) {
            val resId = resources.getIdentifier(
                "status_bar_height", "dimen", "android"
            )
            statusBarHeightFallback = if (resId != 0) {
                resources.getDimensionPixelSize(resId)
            } else {
                0
            }
        }
        return statusBarHeightFallback
    }

    /**
     * Whether the sheet leaves the library behind the status icons.
     * True for the wrap-content Peek sheet even when expanded; a Peek
     * sheet tall enough to reach the top (small landscape screens)
     * still counts as covering it. The sheet's position is taken on
     * screen, not relative to its parent, so split-screen and
     * freeform windows (where the sheet can sit far below the status
     * bar while its parent-relative top is 0) read correctly. The
     * icons sit at the vertical center of the bar, so the sheet
     * uncovers them once its top edge passes that center; a sheet
     * top exactly at the bar's bottom edge (Peek) is uncovered.
     */
    private fun isStatusBarUncovered(
        bottomSheet: View,
        slideOffset: Float? = null
    ): Boolean {
        val statusBarHeight = statusBarHeight()
        if (statusBarHeight <= 0) {
            return when {
                nowPlayingScreen == NowPlayingScreen.Peek -> true
                slideOffset != null -> slideOffset < 0.95f
                else -> panelState != STATE_EXPANDED
            }
        }
        if (!ViewCompat.isLaidOut(bottomSheet)) {
            // No position yet (first insets dispatch): fall back to
            // the panel state instead of reading a 0 location as
            // "covering the bar" and turning the library scrim off.
            return when {
                nowPlayingScreen == NowPlayingScreen.Peek -> true
                slideOffset != null -> slideOffset < 0.95f
                else -> panelState != STATE_EXPANDED
            }
        }
        bottomSheet.getLocationOnScreen(sheetLocationOnScreen)
        return sheetLocationOnScreen[1] * 2 > statusBarHeight
    }

    /**
     * Keeps the status icons (and the contrast scrim) matched to the
     * surface actually behind the status bar. Only threshold
     * crossings flip the icons, so the Peek sheet — which never
     * covers the bar — no longer flip-flops between the library
     * appearance on drag down and the player appearance on expand.
     */
    private fun syncStatusBarWithPanelCoverage(
        bottomSheet: View = binding.sheetView,
        slideOffset: Float? = null
    ) {
        if (!::bottomSheetBehavior.isInitialized ||
            !::nowPlayingScreen.isInitialized
        ) {
            return
        }
        if (isStatusBarUncovered(bottomSheet, slideOffset)) {
            if (!statusBarsShowingLibrary) {
                statusBarsShowingLibrary = true
                setLightStatusBar(libraryLightStatusBar())
            }
            // The library is behind the bar, so the readability
            // scrim belongs on — including during a drag hold with
            // the sheet parked below the bar, where it previously
            // stayed off until the collapse plus 350ms. The restore
            // is anchored to the icon flip, and re-covering the bar
            // cancels it, so a normal slide does not flash it.
            if (pendingScrimRestore == null &&
                statusBarContrastEnforced != true
            ) {
                scheduleScrimRestore()
            }
        } else {
            // The player covers the bar again: a delayed scrim
            // restore from a just-finished collapse must not fire,
            // and if it already did, the scrim comes back off so it
            // cannot draw a strip over the player surface.
            cancelPendingScrimRestore()
            setSystemBarContrastEnforced(statusEnforced = false)
            if (statusBarsShowingLibrary) {
                statusBarsShowingLibrary = false
                if (pendingStatusBarLight != null) {
                    schedulePendingSystemBarAppearance()
                } else {
                    setLightStatusBar(playerBarAppearance().first)
                }
            } else if (pendingStatusBarLight != null &&
                pendingLightStatusBar == null &&
                SystemClock.uptimeMillis() >= pendingStatusBarFlipAtMs
            ) {
                // The flip came due during a drag hold over the bar;
                // fire it now instead of leaving stale icons until
                // the panel settles expanded.
                schedulePendingSystemBarAppearance()
            }
        }
    }

    /**
     * Re-syncs the navigation bar icons for the current panel state.
     * Used on insets changes, where the status bar was previously
     * the only bar re-checked.
     */
    private fun syncNavigationBarWithPanelState(bottomSheet: View) {
        if (!::bottomSheetBehavior.isInitialized ||
            !::nowPlayingScreen.isInitialized
        ) {
            return
        }
        when (panelState) {
            STATE_EXPANDED -> {
                if (pendingNavigationBarLight != null) {
                    if (pendingLightNavigationBar == null) {
                        schedulePendingSystemBarAppearance()
                    }
                } else {
                    navigationBarsShowingLibrary = false
                    setLightNavigationBar(playerBarAppearance().second)
                }
            }
            STATE_COLLAPSED, STATE_HIDDEN -> {
                navigationBarsShowingLibrary = true
                setLightNavigationBar(libraryLightNavigationBar())
            }
            else -> updateSystemBarsForSlide(bottomSheet, estimatedSlideOffset())
        }
    }

    /**
     * Slide offset estimated from the sheet's current position, for
     * the states where no onSlide callback is delivering one
     * (restored mid-settle, insets change or resume while dragging).
     */
    private fun estimatedSlideOffset(): Float {
        val parent = binding.sheetView.parent as? View ?: return lastSlideOffset
        val collapsedTop = parent.height - bottomSheetBehavior.peekHeight
        // Expanded top is not 0 for the wrap-content Peek sheet;
        // assuming it was underestimated the offset mid-settle,
        // skewing the nav blend and accessibility fades.
        val expandedTop = parent.height - binding.sheetView.height
        val travel = collapsedTop - expandedTop
        if (travel <= 0) return lastSlideOffset
        return ((collapsedTop - binding.sheetView.top).toFloat() / travel)
            .coerceIn(-1f, 1f)
    }

    private fun cachedLibraryNavigationBarColor(): Int {
        val key = ::binding.isInitialized &&
            navigationView is BottomNavigationView &&
            navigationView.isVisible
        val cached = cachedLibraryNavColor
        if (cached != null && cachedLibraryNavColorKey == key) {
            return cached
        }
        val color = libraryNavigationBarColor()
        cachedLibraryNavColor = color
        cachedLibraryNavColorKey = key
        return color
    }

    /**
     * Flips each bar's icons as the sliding panel stops covering it,
     * instead of waiting for the collapsed state. Waiting meant the
     * status icons sat in their player appearance over the library
     * for the whole slide, and the scrim restore at collapse then
     * flashed a light strip behind the bars. The status bar is
     * uncovered once the sheet's top edge passes the icons; the
     * navigation bar follows the player's fade: its surface blends
     * with the library color as its alpha drops (zero at a slide
     * offset of 0.2, fully opaque at 0.4), so the icons flip when
     * the blended color crosses to the library side instead of at a
     * fixed offset that left them low-contrast against the blend.
     * A pending reveal flip stays in charge of the navigation bar
     * while it is waiting, so the icons keep syncing with the
     * circle; the fixed threshold applies then.
     */
    private fun updateSystemBarsForSlide(bottomSheet: View, slideOffset: Float) {
        syncStatusBarWithPanelCoverage(bottomSheet, slideOffset)

        val pendingNavigation = pendingNavigationBarLight
        if (pendingNavigation != null) {
            val navigationUncovered =
                slideOffset <= NAVIGATION_BAR_SLIDE_THRESHOLD
            if (navigationUncovered && !navigationBarsShowingLibrary) {
                navigationBarsShowingLibrary = true
                setLightNavigationBar(libraryLightNavigationBar())
            } else if (!navigationUncovered && navigationBarsShowingLibrary) {
                navigationBarsShowingLibrary = false
                schedulePendingSystemBarAppearance()
            } else if (!navigationUncovered &&
                pendingLightNavigationBar == null &&
                SystemClock.uptimeMillis() >= pendingNavigationBarFlipAtMs
            ) {
                // Came due during a drag hold over the bar.
                schedulePendingSystemBarAppearance()
            }
            return
        }

        val playerAlpha = ((slideOffset - 0.2F) / 0.2F).coerceIn(0f, 1f)
        // Outside the fade range the blended color is just one
        // endpoint; skip the theme resolves and contrast math on
        // every slide event there. The library color is cached
        // (keyed by bottom-nav visibility, which decides which
        // surface sits behind the bar) instead of resolving the
        // theme attribute per slide event.
        val libraryColor = cachedLibraryNavigationBarColor()
        val blendedColor = when (playerAlpha) {
            0f -> libraryColor
            1f -> playerBarColors().second
            else -> androidx.core.graphics.ColorUtils.blendARGB(
                libraryColor,
                playerBarColors().second,
                playerAlpha
            )
        }
        var lightNavigationBar = lightBarAppearanceFor(blendedColor)
        // Hysteresis in the middle of the fade: holding the sheet
        // around the crossover flipped the icons back and forth
        // with tiny movements (the 0.21-0.39 drag-hold blink).
        // Keep the current appearance until the blend is clearly
        // on one side.
        val current = currentLightNavigationBar
        if (current != null && lightNavigationBar != current &&
            playerAlpha in 0.35f..0.65f
        ) {
            lightNavigationBar = current
        }
        navigationBarsShowingLibrary =
            lightNavigationBar == lightBarAppearanceFor(libraryColor) &&
                playerAlpha == 0f
        setLightNavigationBar(lightNavigationBar)
    }

    private fun handleBackPress(): Boolean {
        if (panelState == STATE_EXPANDED ||
            panelState == STATE_DRAGGING ||
            (panelState == STATE_SETTLING && panelStateBefore != STATE_EXPANDED)) {
            collapsePanel()
            return true
        }
        return false
    }

    /**
     * Re-syncs the bars after the player fragment was recreated
     * (style switch or a preference that rebuilds it). The scheme
     * may not re-emit at all when it is unchanged, so waiting for
     * the collector/fragment report left the bars in the previous
     * style's appearance; a pending flip keeps its due time but
     * takes the new style's formula. The new fragment view also
     * starts with default alpha/visibility, so the slide fades are
     * re-applied for the current panel state.
     */
    private fun resyncBarsAfterPlayerFragmentChange() {
        if (!::bottomSheetBehavior.isInitialized) return
        refreshPendingBarAppearance()
        setMiniPlayerAlphaProgress(
            when (panelState) {
                STATE_EXPANDED -> 1f
                STATE_COLLAPSED, STATE_HIDDEN -> 0f
                else -> lastSlideOffset
            }
        )
        when (panelState) {
            STATE_EXPANDED -> syncExpandedPlayerBars()
            STATE_COLLAPSED, STATE_HIDDEN -> {
                statusBarsShowingLibrary = true
                navigationBarsShowingLibrary = true
                setLightStatusBar(libraryLightStatusBar())
                setLightNavigationBar(libraryLightNavigationBar())
            }
            else -> updateSystemBarsForSlide(
                binding.sheetView, estimatedSlideOffset()
            )
        }
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
        when (key) {
            TAB_TITLES_MODE -> navigationView.labelVisibilityMode = Preferences.bottomTitlesMode
            HOLD_TAB_TO_SEARCH -> {
                if (preferences.getBoolean(key, true)) {
                    setupNavigationViewGestures()
                } else {
                    clearNavigationViewGestures()
                }
            }
            LIBRARY_CATEGORIES -> updateTabs()
            NOW_PLAYING_SCREEN -> {
                chooseFragmentForTheme()
                slidingPanel.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = if (nowPlayingScreen != NowPlayingScreen.Peek) {
                        ViewGroup.LayoutParams.MATCH_PARENT
                    } else {
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                }
                miniPlayerFragment?.setupButtonStyle()
                resyncBarsAfterPlayerFragmentChange()
            }

            // Color mode for the current style. Switching away from
            // an enhanced mode must cancel a pending reveal flip
            // right away: the new scheme is generated asynchronously,
            // and until it emits nothing else notified the activity,
            // so the delayed flip could still fire for a reveal that
            // no longer exists.
            Preferences.getNowPlayingColorSchemeKey(nowPlayingScreen) -> {
                // Any mode switch invalidates a pending flip: its
                // target and due time were computed for the old
                // mode's reveal/crossfade (Peek included, where the
                // status bar must stay in the library appearance).
                // The new scheme's report re-syncs; syncExpanded
                // covers the case where it does not re-emit.
                cancelPendingSystemBarAppearance()
                if (panelState == STATE_EXPANDED) {
                    syncExpandedPlayerBars()
                }
            }

            ADAPTIVE_CONTROLS -> miniPlayerFragment?.setupButtonStyle()
            ADD_EXTRA_CONTROLS -> miniPlayerFragment?.setupExtraControls()
            PROGRESS_BAR_STYLE -> miniPlayerFragment?.setUpProgressStyle()

            CAROUSEL_EFFECT,
            NOW_PLAYING_SMALL_IMAGE,
            PLAYER_BLUR_RADIUS,
            CIRCLE_PLAY_BUTTON -> {
                chooseFragmentForTheme()
                resyncBarsAfterPlayerFragmentChange()
            }

            NOW_PLAYING_IMAGE_CORNER_RADIUS -> {
                miniPlayerFragment?.setupImageStyle()
                chooseFragmentForTheme()
                resyncBarsAfterPlayerFragmentChange()
            }

            SWIPE_DOWN_TO_DISMISS -> bottomSheetBehavior.isHideable =
                Preferences.swipeDownToDismiss

            ENABLE_ROTATION_LOCK -> {
                requestedOrientation = if (preferences.getBoolean(key, false)) {
                    ActivityInfo.SCREEN_ORIENTATION_LOCKED
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }

            USE_FOLDER_ART -> {
                if (preferences.getBoolean(key, false) && !sam.hasGrant(StoragePurpose.COVERS)) {
                    launchOnboardIfNecessary(needsMusicFolderAccess = true)
                }
            }
        }
    }

    private fun launchOnboardIfNecessary(
        needsMusicFolderAccess: Boolean = false
    ) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        val onboardShown = preferences.getBoolean(ONBOARD_SHOWN, false)
        val params = if (onboardShown) {
            // Check permissions state
            val hasPermissions = hasPermissions()

            // Check music folders access state
            val isUseFolderArt = preferences.getBoolean(USE_FOLDER_ART, false)
            val hasMusicFolderAccess = sam.hasGrant(StoragePurpose.COVERS)
            val isFolderAccessRequired = (isUseFolderArt && !hasMusicFolderAccess)

            // Check music folders request state
            val musicFolderPromptShown = preferences.getBoolean(FOLDER_ART_PROMPT_SHOWN, false)
            val mayShowFolderAccessRequest =
                !musicFolderPromptShown || needsMusicFolderAccess || !hasPermissions

            OnboardParams(
                requestPermissions = !hasPermissions,
                requestMusicFolders = mayShowFolderAccessRequest && isFolderAccessRequired,
                mustBeCompleted = !hasPermissions
            )
        } else {
            OnboardParams()
        }
        if (!onboardShown || params.requestPermissions || params.requestMusicFolders) {
            if (params.requestMusicFolders) {
                preferences.edit { putBoolean(FOLDER_ART_PROMPT_SHOWN, true) }
            }
            startActivity(
                Intent(this, OnboardActivity::class.java)
                    .putExtra(OnboardActivity.EXTRA_ONBOARD_PARAMS, params)
            )
        }
    }

    private fun chooseFragmentForTheme() {
        nowPlayingScreen = Preferences.nowPlayingScreen

        val fragment: AbsPlayerFragment = when (nowPlayingScreen) {
            NowPlayingScreen.FullCover -> FullCoverPlayerFragment()
            NowPlayingScreen.Gradient -> GradientPlayerFragment()
            NowPlayingScreen.Peek -> PeekPlayerFragment()
            NowPlayingScreen.Plain -> PlainPlayerFragment()
            NowPlayingScreen.M3 -> M3PlayerFragment()
            NowPlayingScreen.Expressive -> ExpressivePlayerFragment()
            else -> DefaultPlayerFragment()
        }

        supportFragmentManager.commit {
            replace(R.id.player_container, fragment)
        }
        supportFragmentManager.executePendingTransactions()
        playerFragment = whichFragment(R.id.player_container)
        // Style switch while expanded: the new fragment never got
        // onShow (only the panel expand callback sends it), so
        // marquee/lyrics animations stayed stopped until the next
        // collapse/expand.
        if (::bottomSheetBehavior.isInitialized &&
            panelState == STATE_EXPANDED
        ) {
            playerFragment?.onShow()
        }
        miniPlayerFragment = whichFragment(R.id.mini_player_container)
        miniPlayerFragment?.view?.setOnClickListener { expandPanel() }
    }

    private val bottomSheetCallback = object : BottomSheetCallback() {
        @SuppressLint("SwitchIntDef")
        override fun onStateChanged(bottomSheet: View, newState: Int) {
            if (panelStateCurrent != null) {
                panelStateBefore = panelStateCurrent
            }
            panelStateCurrent = newState
            when (newState) {
                STATE_EXPANDED -> onPanelExpanded()
                STATE_COLLAPSED -> onPanelCollapsed()
                STATE_HIDDEN -> {
                    onPanelHidden()
                    playerViewModel.clearQueue(QueueClearingBehavior.RemoveAllSongs)
                }
            }
        }

        override fun onSlide(bottomSheet: View, slideOffset: Float) {
            setMiniPlayerAlphaProgress(slideOffset)
            updateSystemBarsForSlide(bottomSheet, slideOffset)
        }
    }

    companion object {
        private const val BOTTOM_SHEET_HIDDEN = "is_bottom_sheet_hidden"

        // Long enough for the bar icon flip to settle (the scrim
        // flash it prevents faded over ~300ms), short enough that
        // the readability scrim is back promptly outside the player.
        private const val SCRIM_RESTORE_DELAY_MS = 350L

        // Slide offset at which the player has faded out over the
        // navigation bar: its alpha reaches zero at 0.2 (fully opaque
        // at 0.4), so the icons flip exactly when the player surface
        // is gone, not while it is still ~25% opaque over the bar.
        private const val NAVIGATION_BAR_SLIDE_THRESHOLD = 0.2f
    }
}
