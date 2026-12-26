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
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.View.OnTouchListener
import android.view.ViewConfiguration
import android.widget.TextView
import androidx.annotation.CallSuper
import androidx.annotation.LayoutRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.mardous.booming.MainActivity
import com.mardous.booming.R
import com.mardous.booming.core.model.action.NowPlayingAction
import com.mardous.booming.core.model.player.PlayerColorScheme
import com.mardous.booming.core.model.player.PlayerTintTarget
import com.mardous.booming.core.model.player.ProgressState
import com.mardous.booming.core.model.theme.NowPlayingScreen
import com.mardous.booming.data.model.Song
import com.mardous.booming.extensions.getShapeAppearanceModel
import com.mardous.booming.extensions.launchAndRepeatWithViewLifecycle
import com.mardous.booming.extensions.media.asReadableDuration
import com.mardous.booming.extensions.resources.applyColor
import com.mardous.booming.ui.component.preferences.dialog.ExtraInfoPreferenceDialog
import com.mardous.booming.ui.component.views.MusicSlider
import com.mardous.booming.ui.screen.player.PlayerAnimator
import com.mardous.booming.ui.screen.player.PlayerViewModel
import com.mardous.booming.util.ANIMATE_PLAYER_CONTROL
import com.mardous.booming.util.DISPLAY_ALBUM_TITLE
import com.mardous.booming.util.DISPLAY_EXTRA_INFO
import com.mardous.booming.util.ENABLE_SCROLLING_TEXT
import com.mardous.booming.util.NOW_PLAYING_EXTRA_INFO
import com.mardous.booming.util.PREFER_ALBUM_ARTIST_NAME
import com.mardous.booming.util.Preferences
import com.mardous.booming.util.PROGRESS_BAR_STYLE
import com.mardous.booming.util.SQUIGGLY_SEEK_BAR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import java.lang.ref.WeakReference

/**
 * @author Christians M. A. (mardous)
 */
abstract class AbsPlayerControlsFragment(@LayoutRes layoutRes: Int) : Fragment(layoutRes),
    View.OnClickListener,
    View.OnLongClickListener,
    SharedPreferences.OnSharedPreferenceChangeListener,
    SkipButtonTouchHandler.Callback {

    val playerViewModel: PlayerViewModel by activityViewModel()

    protected var playerFragment: AbsPlayerFragment? = null
    private var playerAnimator: PlayerAnimator? = null

    protected open val playPauseFab: FloatingActionButton? = null
    protected open val musicSlider: MusicSlider? = null
    protected open val repeatButton: MaterialButton? = null
    protected open val shuffleButton: MaterialButton? = null
    protected open val songTotalTime: TextView? = null
    protected open val songCurrentProgress: TextView? = null
    protected open val songTitleView: TextView? = null
    protected open val songArtistView: TextView? = null
    protected open val songInfoView: TextView? = null

    protected var isControlAnimationEnabled: Boolean = false
        private set

    protected val isShuffleModeOn: Boolean
        get() = playerViewModel.shuffleModeEnabled

    protected val isRepeatModeOn: Boolean
        get() = playerViewModel.repeatMode != Player.REPEAT_MODE_OFF

    private var lastPlaybackControlsColor: Int = 0
    private var lastDisabledPlaybackControlsColor: Int = 0

    private var isShown = false

    // Song the current drag started on; a seek is only committed if
    // the same song is still playing when the drag ends (the song
    // may auto-advance mid-drag, and the dragged position would
    // otherwise seek the new song, possibly past its end).
    private var dragSongId: Long? = null

    // Song a keyboard/TalkBack change belonged to, recorded when the
    // change fires. Their commit is posted, so without this an
    // auto-advance in between would seek the next song to the
    // previous song's chosen position.
    private var pendingSeekSongId: Long? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        playerFragment = parentFragment as? AbsPlayerFragment
            ?: error("${javaClass.name} must be a child of ${AbsPlayerFragment::class.java.name}")
    }

    override fun onDetach() {
        super.onDetach()
        playerFragment = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isControlAnimationEnabled = Preferences.animateControls
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.layoutDirection = View.LAYOUT_DIRECTION_LTR
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.colorSchemeFlow.collect { scheme ->
                lastPlaybackControlsColor = scheme.onSurfaceColor
                lastDisabledPlaybackControlsColor = scheme.onSurfaceVariantColor
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            combine(playerViewModel.currentSongFlow, playerViewModel.nextSongFlow)
            { currentSong, nextSong -> Pair(currentSong, nextSong) }.collect { (current, next) ->
                onSongInfoChanged(current, next)
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.extraInfoFlow.collect { extraInfo ->
                onExtraInfoChanged(extraInfo)
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.isPlayingFlow.collect { isPlaying ->
                onUpdatePlayPause(isPlaying)
                musicSlider?.animateSquigglyProgress = isPlaying && isSliderVisible
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.repeatModeFlow.collect { repeatMode ->
                onUpdateRepeatMode(repeatMode)
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            playerViewModel.shuffleModeFlow.collect { shuffleMode ->
                onUpdateShuffleMode(shuffleMode)
            }
        }
        viewLifecycleOwner.launchAndRepeatWithViewLifecycle {
            combine(
                playerViewModel.progressFlow,
                playerViewModel.durationFlow
            ) { progress, duration -> ProgressState(progress, duration) }
                .filter { progress -> progress.mayUpdateUI }
                .collectLatest { progress ->
                    if (musicSlider?.isTrackingTouch == false) {
                        onUpdateSlider(progress.progress, progress.total)
                    }
                }
        }
        Preferences.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onStart() {
        super.onStart()
        playerAnimator = onCreatePlayerAnimator()
        if (Preferences.circularPlayButton) {
            playPauseFab?.shapeAppearanceModel = requireContext().getShapeAppearanceModel(
                com.google.android.material.R.style.ShapeAppearance_Material3_Corner_Large,
                R.style.CircularShapeAppearance
            )
        }
        songTotalTime?.setOnClickListener(this)
        songInfoView?.setOnLongClickListener(this)
        setUpProgressSlider()
    }

    override fun onResume() {
        super.onResume()
        // The progress style may have changed while paused (Settings,
        // backup restore) without the preference listener reaching
        // us; re-read it instead of showing the stale style.
        musicSlider?.setProgressBarStyle(Preferences.progressBarStyle)
        musicSlider?.animateSquigglyProgress =
            playerViewModel.isPlaying && isSliderVisible
        val isShown = (activity as? MainActivity)?.panelState == STATE_EXPANDED
        if (isShown && playerAnimator?.isPrepared == true) {
            onShow()
        } else if (!isShown && playerAnimator?.isPrepared == false) {
            onHide()
        } else {
            onShow()
        }
    }

    override fun onClick(view: View) {
        when (view) {
            songTotalTime -> {
                val preferRemainingTime = Preferences.preferRemainingTime
                Preferences.preferRemainingTime = !preferRemainingTime
            }
        }
    }

    override fun onLongClick(view: View): Boolean {
        if (view.id == R.id.songInfo) {
            ExtraInfoPreferenceDialog
                .nowPlaying()
                .show(childFragmentManager, "NOW_PLAYING_EXTRA_INFO")
            return true
        }
        return false
    }

    override fun onSkipButtonHold(direction: Int) {
        when (direction) {
            SkipButtonTouchHandler.DIRECTION_NEXT -> playerViewModel.seekForward()
            SkipButtonTouchHandler.DIRECTION_PREVIOUS -> playerViewModel.seekBack()
        }
    }

    override fun onSkipButtonTap(direction: Int) {
        when (direction) {
            SkipButtonTouchHandler.DIRECTION_NEXT -> playerViewModel.seekToNext()
            SkipButtonTouchHandler.DIRECTION_PREVIOUS -> playerViewModel.seekToPrevious()
        }
    }

    protected fun getSkipButtonTouchHandler(direction: Int): SkipButtonTouchHandler {
        return SkipButtonTouchHandler(direction, this)
    }

    private fun setUpProgressSlider() {
        musicSlider?.setProgressBarStyle(Preferences.progressBarStyle)
        musicSlider?.setListener(object : MusicSlider.Listener {
            override fun onProgressChanged(slider: MusicSlider, progress: Long, fromUser: Boolean) {
                if (fromUser) {
                    pendingSeekSongId = playerViewModel.currentSong.id
                    onUpdateSlider(progress, playerViewModel.duration)
                }
            }

            override fun onStartTrackingTouch(slider: MusicSlider) {
                dragSongId = playerViewModel.currentSong.id
                pendingSeekSongId = null
            }

            override fun onSeekCommitted(slider: MusicSlider, value: Long) {
                val startedOn = dragSongId ?: pendingSeekSongId
                dragSongId = null
                pendingSeekSongId = null
                // The committed value is the one the user chose, even
                // if playback has moved the thumb on since; but if
                // the song changed since the change was made (e.g.
                // auto-advance before a posted TalkBack commit ran),
                // it must not seek the new song.
                if (startedOn == null || startedOn == playerViewModel.currentSong.id) {
                    playerViewModel.seekTo(value)
                }
            }

            override fun onTrackingCancelled(slider: MusicSlider) {
                // A cancelled drag commits nothing, and must not
                // leave dragSongId set to suppress the next
                // keyboard/TalkBack seek on a different song.
                dragSongId = null
                pendingSeekSongId = null
            }

            override fun onStopTrackingTouch(slider: MusicSlider) {
                onSeekCommitted(slider, slider.value)
            }
        })
    }

    private fun onUpdateSlider(progress: Long, total: Long) {
        // MusicSlider works in Long milliseconds (scaling down only
        // its internal views), so media longer than ~24.8 days stays
        // seekable; a negative/unset duration collapses to 0.
        val totalClamped = total.coerceAtLeast(0L)
        musicSlider?.valueTo = totalClamped
        musicSlider?.value = progress.coerceIn(0L, totalClamped)
        songCurrentProgress?.text = progress.asReadableDuration()
        songTotalTime?.text = if (Preferences.preferRemainingTime) {
            (total - progress).coerceAtLeast(0L).asReadableDuration()
        } else {
            total.asReadableDuration()
        }
    }

    protected open fun onCreatePlayerAnimator(): PlayerAnimator? = null

    protected abstract fun onSongInfoChanged(currentSong: Song, nextSong: Song)

    protected abstract fun onExtraInfoChanged(extraInfo: String?)

    protected abstract fun onUpdatePlayPause(isPlaying: Boolean)

    open fun onUpdateRepeatMode(repeatMode: Int) {
        val iconResource = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> R.drawable.ic_repeat_one_24dp
            else -> R.drawable.ic_repeat_24dp
        }
        repeatButton?.let {
            it.setIconResource(iconResource)
            it.applyColor(
                getPlaybackControlsColor(repeatMode != Player.REPEAT_MODE_OFF),
                isIconButton = true
            )
        }
    }

    open fun onUpdateShuffleMode(shuffleModeEnabled: Boolean) {
        shuffleButton?.applyColor(
            getPlaybackControlsColor(shuffleModeEnabled),
            isIconButton = true
        )
    }

    fun setMarquee(vararg textView: TextView?, marquee: Boolean) {
        if (isShown) {
            playerFragment?.setMarquee(textView = textView, marquee = marquee)
        }
    }

    /**
     * Called to notify that the player has been expanded.
     */
    // Peek keeps its controls (and slider) visible while collapsed;
    // every other style's slider is offscreen then, so its wave
    // redraw loop should not run.
    private val isSliderVisible: Boolean
        get() = isShown || Preferences.nowPlayingScreen == NowPlayingScreen.Peek

    internal open fun onShow() {
        isShown = true
        musicSlider?.animateSquigglyProgress = playerViewModel.isPlaying
        playerAnimator?.start()
        setMarquee(songTitleView, songArtistView, songInfoView, marquee = true)
    }

    /**
     * Called to notify that the player has been collapsed.
     */
    internal open fun onHide() {
        // Stop the squiggly redraw loop while the panel is collapsed
        // offscreen; onShow restores it from the playing state.
        if (Preferences.nowPlayingScreen != NowPlayingScreen.Peek) {
            musicSlider?.animateSquigglyProgress = false
        }
        playerAnimator?.prepare()
        setMarquee(songTitleView, songArtistView, songInfoView, marquee = false)
        isShown = false
    }

    abstract fun getTintTargets(scheme: PlayerColorScheme): List<PlayerTintTarget>

    protected fun setViewAction(view: View, action: NowPlayingAction) =
        playerFragment?.setViewAction(view, action)

    protected fun getSongArtist(song: Song) =
        playerFragment?.getSongArtist(song)

    protected fun getNextSongInfo(nextSong: Song) =
        playerFragment?.getNextSongInfo(nextSong)

    protected fun isExtraInfoEnabled() =
        playerFragment?.isExtraInfoEnabled() ?: false

    protected fun getPlaybackControlsColor(
        isEnabled: Boolean,
        controlColor: Int = lastPlaybackControlsColor,
        disabledControlColor: Int = lastDisabledPlaybackControlsColor
    ) = if (isEnabled) controlColor else disabledControlColor

    @CallSuper
    protected open fun onControlAnimationStateChanged(isEnabled: Boolean) {
        playerAnimator?.isEnabled = isEnabled
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (view == null) return
        when (key) {
            ANIMATE_PLAYER_CONTROL -> {
                isControlAnimationEnabled = sharedPreferences.getBoolean(key, true)
                onControlAnimationStateChanged(isControlAnimationEnabled)
            }
            PROGRESS_BAR_STYLE, SQUIGGLY_SEEK_BAR -> {
                // Reading progressBarStyle also migrates/honours a
                // legacy-switch change from a backup restore.
                musicSlider?.setProgressBarStyle(Preferences.progressBarStyle)
                musicSlider?.animateSquigglyProgress =
                    playerViewModel.isPlaying && isSliderVisible
            }
            ENABLE_SCROLLING_TEXT -> {
                val marquee = sharedPreferences.getBoolean(key, false)
                setMarquee(songTitleView, songArtistView, songInfoView, marquee = marquee)
            }
            DISPLAY_ALBUM_TITLE,
            PREFER_ALBUM_ARTIST_NAME -> onSongInfoChanged(playerViewModel.currentSong, playerViewModel.nextSong)
            DISPLAY_EXTRA_INFO,
            NOW_PLAYING_EXTRA_INFO -> {
                lifecycleScope.launch {
                    val extraInfo = withContext(Dispatchers.IO) {
                        playerViewModel.getExtraInfo(playerViewModel.currentSong)
                    }
                    onExtraInfoChanged(extraInfo)
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        Preferences.unregisterOnSharedPreferenceChangeListener(this)
    }
}

class SkipButtonTouchHandler(
    private val direction: Int,
    private val callback: Callback
) : OnTouchListener {

    interface Callback {
        fun onSkipButtonHold(direction: Int)
        fun onSkipButtonTap(direction: Int)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var isHolding = false
    private var touchedViewRef: WeakReference<View>? = null
    private var touchSlop: Int = -1

    private val repeatRunnable = object : Runnable {
        override fun run() {
            val view = touchedViewRef?.get()
            if (view != null && view.isEnabled) {
                isHolding = true
                callback.onSkipButtonHold(direction)
                handler.postDelayed(this, SKIP_TRIGGER_NORMAL_INTERVAL_MILLIS)
            } else {
                cancel()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (touchSlop < 0) {
            touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop
        }

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                touchedViewRef = WeakReference(view)
                isHolding = false
                view.isPressed = true
                handler.postDelayed(repeatRunnable, SKIP_TRIGGER_INITIAL_INTERVAL_MILLIS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointInsideView(event.x, event.y, view)) {
                    cancel()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(repeatRunnable)
                val wasPressed = view.isPressed
                view.isPressed = false

                if (event.action == MotionEvent.ACTION_UP && !isHolding && wasPressed) {
                    if (isPointInsideView(event.x, event.y, view)) {
                        callback.onSkipButtonTap(direction)
                    }
                }

                touchedViewRef?.clear()
                touchedViewRef = null
                isHolding = false
                return true
            }
        }
        return false
    }

    private fun isPointInsideView(x: Float, y: Float, view: View): Boolean {
        return x >= -touchSlop && x <= view.width + touchSlop &&
                y >= -touchSlop && y <= view.height + touchSlop
    }

    private fun cancel() {
        handler.removeCallbacks(repeatRunnable)
        touchedViewRef?.get()?.isPressed = false
        touchedViewRef = null
        isHolding = false
    }

    companion object {
        private const val SKIP_TRIGGER_INITIAL_INTERVAL_MILLIS = 1000L
        private const val SKIP_TRIGGER_NORMAL_INTERVAL_MILLIS = 250L

        const val DIRECTION_NEXT = 1
        const val DIRECTION_PREVIOUS = 2
    }
}