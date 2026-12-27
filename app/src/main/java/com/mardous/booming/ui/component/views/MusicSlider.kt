package com.mardous.booming.ui.component.views

import android.content.Context
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.provider.Settings
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.SeekBar
import kotlin.math.roundToLong
import androidx.core.content.withStyledAttributes
import com.google.android.material.slider.Slider
import com.mardous.booming.R
import com.mardous.booming.core.model.player.ProgressBarStyle
import com.mardous.booming.extensions.resources.applyColor
import com.mardous.booming.extensions.resources.withAlpha
import com.mardous.booming.util.Preferences

/**
 * @author Christians M.A. (mardous)
 */
class MusicSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var listener: Listener? = null
    private var internalView: View? = null
    val progressView get() = internalView

    private val seekBar get() = internalView as? SeekBar
    private val slider get() = internalView as? Slider

    private var thumbHeight = -1
    private var trackHeight = -1
    private var style: ProgressBarStyle = ProgressBarStyle.Default

    // Full (middle-of-track) gap for the Flat style: twice the layout's
    // thumbTrackGapSize, matching the gap the Slider used to cut around
    // its invisible thumb. The Flat track is drawn by drawFlatTrack()
    // instead of the Slider itself, see there for why.
    private var flatFullGapSize = 0

    // Active colour for the Flat style. The internal Slider's own track
    // tints are kept transparent (its end dot is redrawn under the
    // active segment by drawFlatTrack), so the colour cannot be read
    // back from it.
    private var flatColor: Int = Color.TRANSPARENT

    // The Flat end dot is drawn in flatColor itself (the song colour,
    // like a Material 3 LinearProgressIndicator's stop indicator), so
    // it follows colour changes and merges seamlessly under the active
    // segment at the end instead of keeping the theme tick colour.
    private val flatPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flatRect = RectF()

    // Style requested while the user is dragging; applied on release so the
    // internal view is never swapped out from under an active touch (which
    // would leave isTrackingTouch stuck on and freeze progress updates).
    private var pendingStyle: ProgressBarStyle? = null

    // Squiggly wave animation on/off, kept here so it survives the
    // internal SeekBar being dropped on detach / style switch.
    private var squigglyAnimate: Boolean = false

    // Authoritative range/progress/colour, kept on the wrapper instead
    // of being read back from whichever internal view happens to be
    // inflated. The internal Slider works in Float units (and is
    // scaled down for very long media, see internalRange), the
    // SeekBar in Int units, and Flat's tints are transparent, so
    // reading state back from them lost or distorted values on
    // detach, style switch and for zero/negative durations.
    // hasExplicitColor distinguishes "no colour set yet, use the
    // theme colour" from a deliberately transparent colour.
    private var rangeMin: Int = 0
    private var rangeMax: Int = 0
    private var progressValue: Int = 0
    private var colorValue: Int = Color.TRANSPARENT
    private var hasExplicitColor: Boolean = false

    // Wave phase of the outgoing SquigglyProgress, handed to the next
    // one so the wave does not jump back to phase 0 on style switch /
    // panel reopen.
    private var squigglyPhase: Float = 0f

    // Drag bookkeeping: position/range when the drag started, and
    // whether the gesture was cancelled or the range changed under it
    // (song auto-advanced mid-drag). A cancelled/invalidated drag
    // must not commit a seek.
    private var dragStartValue: Int = 0
    private var dragStartRangeMax: Int = 0
    private var dragCancelled: Boolean = false

    // Label for the internal view, kept here so it survives the internal
    // view being swapped/dropped. Not set on this wrapper itself, which
    // would make the wrapper a second, duplicate accessibility node.
    private var sliderLabel: CharSequence? = null
    private var hasExplicitLabel: Boolean = false

    // Watches the system animator duration scale while attached so
    // toggling "remove animations" mid-session starts/stops the wave
    // immediately instead of at the next play/pause.
    private val reduceMotionObserver = object : ContentObserver(
        Handler(Looper.getMainLooper())
    ) {
        override fun onChange(selfChange: Boolean) {
            applySquigglyAnimate()
        }
    }


    var isTrackingTouch: Boolean = false
        private set

    // Value of the last seek committed through onStopTrackingTouch, used
    // to de-duplicate the posted keyboard/accessibility commit below
    // against a touch commit for the same position.
    private var lastCommittedValue: Int? = null

    var currentColor: Int
        set(value) {
            colorValue = value
            hasExplicitColor = true
            if (style == ProgressBarStyle.Flat) {
                flatColor = value
            }
            if (internalView == null) {
                // Colour animation may keep running while detached; the
                // wrapper state above is restored on re-attach.
                return
            }
            if (style == ProgressBarStyle.Flat) {
                // No applyFlatTransparency() here: the internal Slider's
                // tints were made transparent once at inflate/attach, and
                // this setter runs per frame during colour animations.
                invalidate()
            } else {
                seekBar?.applyColor(value)
                slider?.applyColor(value)
            }
        }
        get() = if (hasExplicitColor) {
            colorValue
        } else if (style == ProgressBarStyle.Flat) {
            flatColor
        } else {
            seekBar?.progressTintList?.defaultColor
                ?: slider?.trackActiveTintList?.defaultColor
                ?: Color.TRANSPARENT
        }

    var animateSquigglyProgress: Boolean
        get() = squigglyAnimate
        set(value) {
            squigglyAnimate = value
            applySquigglyAnimate()
        }

    private fun applySquigglyAnimate() {
        (seekBar?.progressDrawable as? SquigglyProgress)?.animate =
            squigglyAnimate && !isReduceMotionEnabled()
    }

    // Respect the system "remove animations" setting: no wavy motion
    // (and no grow/flatten transition, since the drawable then never
    // leaves the flat state) when the animator duration scale is 0.
    private fun isReduceMotionEnabled(): Boolean =
        !isInEditMode && Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f

    // Range length in wrapper units; 0 for a zero/negative duration.
    private val rangeLength: Long
        get() = (rangeMax.toLong() - rangeMin.toLong()).coerceAtLeast(0L)

    // Units the internal Material Slider works in. Its value is a
    // Float, which cannot represent every millisecond beyond ~4.66
    // hours (2^24 ms), so very long media is scaled down to a capped
    // unit count and mapped back on read; normal songs keep exact
    // millisecond units. Always at least 1 so the Slider's
    // valueFrom < valueTo requirement holds even for a zero duration.
    private val internalRange: Float
        get() = rangeLength.coerceIn(1L, MAX_INTERNAL_UNITS).toFloat()

    private fun toInternalValue(progress: Int): Float {
        val length = rangeLength
        if (length == 0L) return 0f
        val fraction = (progress.toLong() - rangeMin.toLong()).toDouble() / length
        return (fraction.coerceIn(0.0, 1.0) * internalRange).toFloat()
    }

    private fun fromInternalValue(internal: Float): Int {
        val length = rangeLength
        if (length == 0L) return rangeMin
        val fraction = (internal / internalRange).coerceIn(0f, 1f).toDouble()
        return (rangeMin.toLong() + (fraction * length).roundToLong())
            .coerceIn(rangeMin.toLong(), rangeMax.toLong()).toInt()
    }

    var valueFrom: Int
        set(valueFrom) {
            if (isTrackingTouch && valueFrom == rangeMin) return
            rangeMin = valueFrom
            progressValue = progressValue.coerceIn(
                minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
            )
            applyRangeToInternal()
        }
        get() = rangeMin

    var valueTo: Int
        set(valueTo) {
            if (isTrackingTouch && valueTo == rangeMax) {
                // Same range re-written during the drag (the controls
                // echo progress+duration on every drag update); do
                // not touch the internal view under the thumb.
                return
            }
            if (isTrackingTouch && valueTo != dragStartRangeMax) {
                // The song changed under the drag (auto-advance); the
                // dragged position belongs to the old song.
                dragCancelled = true
            }
            rangeMax = valueTo
            progressValue = progressValue.coerceIn(
                minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
            )
            applyRangeToInternal()
        }
        get() = rangeMax

    var value: Int
        set(value) {
            val clamped = value.coerceIn(
                minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
            )
            if (isTrackingTouch) {
                // Playback updates must not fight the user's drag
                // (even a same-value write can jitter the thumb
                // through Float rounding on long media); the dragged
                // position wins and commits on release.
                return
            }
            progressValue = clamped
            applyValueToInternal()
            updateStateDescription()
        }
        get() = progressValue

    // Push rangeMin/rangeMax/progressValue into the internal view in
    // an order that never violates its constraints (SeekBar min <=
    // max, Slider valueFrom < valueTo, value inside the range).
    private fun applyRangeToInternal() {
        seekBar?.let {
            // SeekBar requires min <= max; a degenerate wrapper range
            // collapses to a single point instead of throwing.
            val seekMin = minOf(rangeMin, rangeMax)
            val seekMax = maxOf(rangeMin, rangeMax)
            if (seekMax < it.min) it.min = seekMax
            if (seekMin > it.max) it.max = seekMin
            it.min = seekMin
            it.max = seekMax
            it.progress = progressValue.coerceIn(seekMin, seekMax)
        }
        slider?.let {
            // Set valueTo first when growing, valueFrom first when
            // shrinking, so valueFrom < valueTo always holds; the
            // internal range is always 0..internalRange.
            if (internalRange > it.valueTo) {
                it.valueTo = internalRange
                it.valueFrom = 0f
            } else {
                it.valueFrom = 0f
                it.valueTo = internalRange
            }
            it.value = toInternalValue(progressValue)
                .coerceIn(it.valueFrom, it.valueTo)
            // No stepSize: it would quantise dragging to 1% steps.
            // Keyboard stepping is normalised in the key listener.
        }
        updateSeekBarKeyIncrement()
        updateStateDescription()
        if (style == ProgressBarStyle.Flat) invalidate()
    }

    private fun applyValueToInternal() {
        seekBar?.progress = progressValue.coerceIn(
            minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
        )
        slider?.let {
            it.value = toInternalValue(progressValue)
                .coerceIn(it.valueFrom, it.valueTo)
        }
        if (style == ProgressBarStyle.Flat) invalidate()
    }

    // TalkBack state description with real times ("1:23 of 4:56")
    // instead of only a percentage. Updated only when the text
    // actually changes, so per-frame progress does not spam it.
    private var lastStateDescription: String? = null

    private fun updateStateDescription() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val view = internalView ?: return
        val text = if (rangeLength == 0L) {
            null
        } else {
            "${formatTime(progressValue.toLong() - rangeMin)} of " +
                formatTime(rangeLength)
        }
        if (text != lastStateDescription) {
            lastStateDescription = text
            view.stateDescription = text
        }
    }

    private fun formatTime(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    init {
        // The seek bar is always LTR (the player controls root forces
        // LTR too); forcing it here keeps the drawn Flat track, the
        // thumb travel and the touch mapping in agreement even if a
        // future layout drops the root override.
        layoutDirection = LAYOUT_DIRECTION_LTR
        if (isInEditMode) {
            // Layout preview: Preferences/Koin are unavailable, so
            // render the default style with the XML range/progress.
            context.withStyledAttributes(attrs, R.styleable.MusicSlider) {
                readSizeAttrs(this)
                rangeMin = getInt(R.styleable.MusicSlider_android_min, 0)
                rangeMax = getInt(R.styleable.MusicSlider_android_max, 100)
                progressValue = getInt(R.styleable.MusicSlider_android_progress, 0)
                    .coerceIn(minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax))
            }
            inflateSliderView(ProgressBarStyle.Default)
        } else {
            context.withStyledAttributes(attrs, R.styleable.MusicSlider) {
                readSizeAttrs(this)
                // An explicitly present squigglyStyle decides (true =
                // Squiggly, false = Default); only when the attribute
                // is absent does the user's preference apply.
                style = if (hasValue(R.styleable.MusicSlider_squigglyStyle)) {
                    if (getBoolean(R.styleable.MusicSlider_squigglyStyle, false)) {
                        ProgressBarStyle.Squiggly
                    } else {
                        ProgressBarStyle.Default
                    }
                } else {
                    Preferences.progressBarStyle
                }
                rangeMin = getInt(R.styleable.MusicSlider_android_min, 0)
                rangeMax = getInt(R.styleable.MusicSlider_android_max, 0)
                progressValue = getInt(R.styleable.MusicSlider_android_progress, rangeMin)
                    .coerceIn(minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax))
                getText(R.styleable.MusicSlider_android_contentDescription)?.let {
                    sliderLabel = it
                    hasExplicitLabel = true
                }
            }
            inflateSliderView(style)
        }
    }

    private fun readSizeAttrs(a: android.content.res.TypedArray) {
        // Non-positive sizes mean "use the theme default"; a zero or
        // negative track height would make the squiggly wave hang or
        // vanish.
        thumbHeight = a.getDimensionPixelSize(
            R.styleable.MusicSlider_musicSliderThumbHeight, -1
        ).takeIf { it > 0 } ?: -1
        trackHeight = a.getDimensionPixelSize(
            R.styleable.MusicSlider_musicSliderTrackHeight, -1
        ).takeIf { it > 0 } ?: -1
    }

    // The SeekBar's default key increment is 1 unit, i.e. 1ms of song.
    // Step by 1% of the range, matching the Material Slider keyboard
    // handling normalised in setupInternalListener.
    private fun updateSeekBarKeyIncrement() {
        seekBar?.let {
            it.keyProgressIncrement =
                (rangeLength / 100L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }
    }

    override fun setEnabled(enabled: Boolean) {
        if (!enabled && isTrackingTouch) {
            // Disabling mid-drag stops touch delivery to the internal
            // view, so its onStopTrackingTouch would never fire and the
            // seek would be lost (and isTrackingTouch stuck on).
            onTrackingStopped()
        }
        super.setEnabled(enabled)
        // Propagate to the internal view (a freshly inflated one picks
        // the state up in inflateSliderView); Flat dims in drawFlatTrack
        // and Squiggly dims via its drawable state + thumb alpha.
        internalView?.isEnabled = enabled
        seekBar?.thumb?.alpha = if (enabled) 255 else DISABLED_ALPHA_INT
        invalidate()
    }

    override fun setContentDescription(contentDescription: CharSequence?) {
        sliderLabel = contentDescription
        hasExplicitLabel = true
        // Keep the label on this wrapper as well so
        // getContentDescription() returns it without overriding
        // the getter (lint GetContentDescriptionOverride).
        super.setContentDescription(contentDescription)
        // The internal Slider/SeekBar is the accessibility node TalkBack
        // lands on, so the label has to live there, not on this wrapper.
        // An explicit null clears the label instead of falling back to
        // the default text.
        internalView?.contentDescription = contentDescription
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isInEditMode) {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                reduceMotionObserver
            )
        }
        if (internalView == null) {
            inflateSliderView(style)
        }
        if (style == ProgressBarStyle.Flat) {
            applyFlatTransparency()
        }
        applySquigglyAnimate()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (!isInEditMode) {
            context.contentResolver.unregisterContentObserver(reduceMotionObserver)
        }
        super.onDetachedFromWindow()
        if (isTrackingTouch) {
            // Detaching mid-drag (panel collapse, fragment removal)
            // cancels the touch without onStopTrackingTouch, so commit
            // the dragged position now instead of losing the seek
            // (unless the gesture was already cancelled/invalidated).
            isTrackingTouch = false
            if (dragCancelled) {
                progressValue = dragStartValue
            } else {
                lastCommittedValue = progressValue
                listener?.onStopTrackingTouch(this)
            }
            dragCancelled = false
        }
        // A style change requested mid-drag will never get its
        // onStopTrackingTouch now; remember it as the style to
        // inflate on re-attach instead of leaving it pending to
        // fire unexpectedly after some later drag.
        pendingStyle?.let {
            style = it
            pendingStyle = null
        }
        detachInternalView()
    }

    override fun onSaveInstanceState(): Parcelable {
        return Bundle().apply {
            putParcelable(KEY_SUPER_STATE, super.onSaveInstanceState())
            putString(KEY_STYLE, style.name)
            putString(KEY_PENDING_STYLE, pendingStyle?.name)
            putInt(KEY_MIN, rangeMin)
            putInt(KEY_MAX, rangeMax)
            putInt(KEY_PROGRESS, progressValue)
            putInt(KEY_COLOR, colorValue)
            putBoolean(KEY_HAS_COLOR, hasExplicitColor)
            putBoolean(KEY_ANIMATE, squigglyAnimate)
            putFloat(KEY_PHASE, squigglyPhase)
            putBoolean(KEY_HAS_LABEL, hasExplicitLabel)
            putCharSequence(KEY_LABEL, sliderLabel)
        }
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        val bundle = state as? Bundle
        if (bundle == null) {
            super.onRestoreInstanceState(state)
            return
        }
        super.onRestoreInstanceState(
            bundle.getParcelable<Parcelable>(KEY_SUPER_STATE)
        )
        rangeMin = bundle.getInt(KEY_MIN, rangeMin)
        rangeMax = bundle.getInt(KEY_MAX, rangeMax)
        progressValue = bundle.getInt(KEY_PROGRESS, progressValue)
            .coerceIn(minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax))
        colorValue = bundle.getInt(KEY_COLOR, colorValue)
        hasExplicitColor = bundle.getBoolean(KEY_HAS_COLOR, hasExplicitColor)
        squigglyAnimate = bundle.getBoolean(KEY_ANIMATE, squigglyAnimate)
        squigglyPhase = bundle.getFloat(KEY_PHASE, squigglyPhase)
        hasExplicitLabel = bundle.getBoolean(KEY_HAS_LABEL, hasExplicitLabel)
        sliderLabel = bundle.getCharSequence(KEY_LABEL)
        pendingStyle = bundle.getString(KEY_PENDING_STYLE)
            ?.let { name -> ProgressBarStyle.entries.firstOrNull { it.name == name } }
        val restoredStyle = bundle.getString(KEY_STYLE)
            ?.let { name -> ProgressBarStyle.entries.firstOrNull { it.name == name } }
        if (restoredStyle != null && restoredStyle != style) {
            detachInternalView()
            inflateSliderView(restoredStyle)
        } else {
            applyRangeToInternal()
            if (hasExplicitColor) {
                // Re-apply through the setter so Flat/tints refresh.
                currentColor = colorValue
            }
            internalView?.contentDescription = effectiveLabel()
            applySquigglyAnimate()
        }
    }

    private fun effectiveLabel(): CharSequence? = if (hasExplicitLabel) {
        sliderLabel
    } else {
        context.getString(R.string.playback_progress)
    }

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun setProgressBarStyle(style: ProgressBarStyle) {
        if (style == this.style) {
            pendingStyle = null
            return
        }
        if (isTrackingTouch) {
            // Defer until the drag ends; swapping now would orphan the
            // touch and leave isTrackingTouch stuck on.
            pendingStyle = style
            return
        }
        pendingStyle = null
        detachInternalView()
        inflateSliderView(style)
    }

    // Drop the internal view, remembering focus/accessibility focus
    // and the wave phase for the replacement. Range/progress/colour
    // live on the wrapper, so nothing else needs capturing.
    private var restoreFocus: Boolean = false
    private var restoreAccessibilityFocus: Boolean = false

    private fun detachInternalView() {
        val view = internalView ?: return
        restoreFocus = view.hasFocus()
        restoreAccessibilityFocus = view.isAccessibilityFocused
        (seekBar?.progressDrawable as? SquigglyProgress)?.let {
            squigglyPhase = it.phaseOffset
        }
        if (!hasExplicitColor) {
            // Carry the current theme colour across the swap so the
            // new style does not flash its own theme colour first.
            colorValue = currentColor
            hasExplicitColor = colorValue != Color.TRANSPARENT
        }
        isTrackingTouch = false
        removeAllViews()
        slider?.clearOnChangeListeners()
        slider?.clearOnSliderTouchListeners()
        seekBar?.setOnSeekBarChangeListener(null)
        view.setOnTouchListener(null)
        view.setOnKeyListener(null)
        view.onFocusChangeListener = null
        internalView = null
        lastStateDescription = null
    }

    private fun inflateSliderView(style: ProgressBarStyle) {
        this.style = style
        val layoutRes = when (style) {
            ProgressBarStyle.Squiggly -> R.layout.music_squiggly_slider
            ProgressBarStyle.Flat -> R.layout.music_flat_progress_slider
            ProgressBarStyle.Default -> R.layout.music_progress_slider
        }
        internalView = LayoutInflater.from(context).inflate(layoutRes, this, false)
        internalView?.layoutDirection = LAYOUT_DIRECTION_LTR
        // No touch dot while sliding, in any style: the Slider draws a
        // halo/ripple circle around the thumb on touch (haloRadius 0dp in
        // the layout alone still showed it, as the circle comes from the
        // Slider's ripple background), and the squiggly SeekBar's style
        // background ripples the same way. Remove the background and make
        // the halo transparent with zero radius so nothing is drawn.
        slider?.let {
            it.haloRadius = 0
            it.haloTintList = TRANSPARENT_TINT
            it.background = null
        }
        seekBar?.background = null
        if (style != ProgressBarStyle.Squiggly) {
            // Default and flat both take the player layout's thumb/track sizes
            // so flat is as thick as default; flat keeps its gap + end dot.
            (internalView as? Slider)?.let {
                if (thumbHeight != -1) {
                    it.thumbHeight = thumbHeight
                }
                if (trackHeight != -1) {
                    it.trackHeight = trackHeight
                }
                if (style == ProgressBarStyle.Flat) {
                    // Fully rounded ends facing the gap, sized from the
                    // effective track height (layout override or theme
                    // default, exactly as Default gets it).
                    it.trackCornerSize = it.trackHeight / 2
                    it.trackInsideCornerSize = it.trackHeight / 2
                    flatFullGapSize = it.thumbTrackGapSize * 2
                    // Recapture the theme colour from the freshly
                    // inflated Slider unless an explicit colour (even
                    // a transparent one) is already set.
                    flatColor = if (hasExplicitColor) {
                        colorValue
                    } else {
                        it.trackActiveTintList?.defaultColor
                            ?: Color.TRANSPARENT
                    }
                    applyFlatTransparency()
                }
            }
        } else {
            // Match the default bar exactly, like Flat does by inheriting:
            // read the effective track/thumb sizes Default would get in
            // this layout (layout override, else the Material theme
            // default) instead of hardcoding 24dp/36dp, which made
            // Squiggly thicker than Default in non-expressive layouts.
            val reference = Slider(context)
            val trackPx = (if (trackHeight != -1) trackHeight else reference.trackHeight)
                .toFloat()
            val thumbHeightPx = if (thumbHeight != -1) thumbHeight else reference.thumbHeight
            (seekBar?.progressDrawable as? SquigglyProgress)?.let { squiggly ->
                // Total wave height = stroke + 2 * amplitude, and the
                // drawable multiplies amplitude by 1.2 (waveSign), so
                // 0.40 + 2 * 1.2 * 0.25 = 1.00 * track height exactly.
                squiggly.strokeWidth = trackPx * 0.40f
                squiggly.lineAmplitude = trackPx * 0.25f
                squiggly.waveLength = trackPx * 1.4f
                // Phase speed proportional to the wavelength, so the
                // wave travels at the same relative speed on every
                // density/track size instead of a fixed px/s.
                squiggly.phaseSpeed = squiggly.waveLength * 0.29f
                squiggly.phaseOffset = squigglyPhase
            }
            // Thumb at exactly Default's thumb size (width from theme,
            // height from layout override or theme).
            seekBar?.thumb = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = reference.thumbWidth / 2f
                setColor(Color.BLACK)
                setSize(reference.thumbWidth, thumbHeightPx)
            }
        }
        // Restore the wrapper state into the fresh internal view,
        // including a deliberately transparent colour.
        applyRangeToInternal()
        if (hasExplicitColor) {
            currentColor = colorValue
        }
        // Snap, don't transition: a freshly inflated SquigglyProgress
        // defaults to a full-height wave, so restoring a paused state
        // through the animate setter would play the 550ms flatten
        // animation on panel reopen / style switch. Play/pause changes
        // still go through animateSquigglyProgress and transition.
        (seekBar?.progressDrawable as? SquigglyProgress)
            ?.setAnimateImmediately(squigglyAnimate && !isReduceMotionEnabled())
        // The internal view is the focusable/accessibility node: give it
        // this wrapper's enabled state and label (an explicit label,
        // including an explicit null, wins over the default), so
        // TalkBack announces what the slider is, not just a percentage.
        internalView?.isEnabled = isEnabled
        internalView?.contentDescription = effectiveLabel()
        seekBar?.thumb?.alpha = if (isEnabled) 255 else DISABLED_ALPHA_INT
        addView(internalView)
        setupInternalListener()
        updateStateDescription()
        if (restoreFocus && isEnabled) {
            // Removing the old internal view dropped input focus (style
            // switch, detach/re-attach); hand it to the replacement.
            internalView?.requestFocus()
        }
        restoreFocus = false
        if (restoreAccessibilityFocus) {
            internalView?.post {
                internalView?.performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                    null
                )
            }
        }
        restoreAccessibilityFocus = false
        invalidate()
    }

    /**
     * Keep the internal Slider invisible in Flat style: the track and its
     * end dot are drawn by [drawFlatTrack], the dot under the active
     * segment so the bar merges over it at the end.
     */
    private fun applyFlatTransparency() {
        slider?.let {
            it.thumbTintList = TRANSPARENT_TINT
            it.trackActiveTintList = TRANSPARENT_TINT
            it.trackInactiveTintList = TRANSPARENT_TINT
            // The end dot is redrawn under the active segment by
            // drawFlatTrack; hide the Slider's own so there is never a
            // double/ghost dot.
            it.tickActiveTintList = TRANSPARENT_TINT
            it.tickInactiveTintList = TRANSPARENT_TINT
        }
    }

    // flatColor at the given opacity, multiplying its own alpha instead
    // of replacing it, so a translucent/transparent song colour stays
    // translucent instead of the inactive track reappearing at 10%.
    private fun flatColorWithAlpha(alphaFraction: Float): Int =
        flatColor.withAlpha(alphaFraction * Color.alpha(flatColor) / 255f)

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (style == ProgressBarStyle.Flat) {
            drawFlatTrack(canvas)
        }
        drawFocusIndicator(canvas)
    }

    // The touch halo is disabled in every style, which also removed
    // the only keyboard-focus indication (Flat has no visible thumb
    // at all). Draw an outline around the bar while the internal
    // view has input focus, so D-pad/keyboard users can see where
    // they are. Touch must never show a ring/halo at the thumb:
    // scrubbing Flat used to draw a pressed-state circle there, and
    // a touch can also leave the view focused, so the outline is
    // suppressed in touch mode as well.
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private fun drawFocusIndicator(canvas: Canvas) {
        val view = internalView ?: return
        if (!view.hasFocus() || view.isInTouchMode) return
        val density = resources.displayMetrics.density
        val baseColor = currentColor
        focusPaint.color = if (Color.alpha(baseColor) == 0) {
            Color.GRAY
        } else {
            baseColor.withAlpha(0.7f * Color.alpha(baseColor) / 255f)
        }
        focusPaint.strokeWidth = 2f * density
        val inset = focusPaint.strokeWidth
        val rect = RectF(
            view.left + inset,
            view.top + inset,
            view.right - inset,
            view.bottom - inset
        )
        val radius = (view.height / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rect, radius, radius, focusPaint)
    }

    /**
     * Draw the Flat track exactly like a Material 3 LinearProgressIndicator,
     * which the Slider's own track cannot reproduce at this thickness:
     *
     * - The active segment is anchored to the start edge and grows from
     *   it: nothing at 0%, then a round head whose diameter grows with
     *   progress until it reaches the full track height (never a thin
     *   vertical pill, a full circle already sitting there at 0%, or the
     *   detached half-circle the Slider drew, whose thumb travel is
     *   inset by half the track height), and only then elongates into
     *   a bar.
     * - The gap between the segments is centred on the progress point and
     *   tapers to 0 over the first/last three track-heights of travel, so
     *   the bar starts flush and merges into the end instead of stopping
     *   one gap short of the dot.
     * - At 100% the active segment spans the full track width and merges
     *   over the end dot, with no inactive cap left peeking out; the
     *   inactive segment also fades out over the last track-height so
     *   its cap cannot show beside the active cap. The end dot is drawn
     *   before (under) the active segment, so it goes under the line
     *   and merges into it as the bar reaches the end, instead of
     *   staying visible on top of the finished bar.
     *
     * Bounds come from the Slider's own track geometry
     * (trackSidePadding/trackWidth/trackCornerSize), so the Flat track
     * occupies exactly the same extent as the Default track.
     */
    private fun drawFlatTrack(canvas: Canvas) {
        val slider = slider ?: return
        val trackHeight = slider.trackHeight.toFloat()
        if (trackHeight <= 0f || slider.trackWidth <= 0) return
        val range = slider.valueTo - slider.valueFrom
        if (range <= 0f) return
        val fraction = ((slider.value - slider.valueFrom) / range).coerceIn(0f, 1f)
        val corner = slider.trackCornerSize.toFloat()
        val left = slider.left + slider.trackSidePadding - corner
        val right = slider.left + slider.trackSidePadding + slider.trackWidth + corner
        val width = right - left
        if (width <= 0f) return
        val centerY = slider.top + slider.height / 2f
        val top = centerY - trackHeight / 2f
        val bottom = centerY + trackHeight / 2f
        val dotRadius = minOf(slider.trackStopIndicatorSize / 2f, width / 2f)

        if (layoutDirection == LAYOUT_DIRECTION_RTL) {
            // Mirror the whole track so the active segment anchors to the
            // right (start) edge instead of the left.
            canvas.save()
            canvas.scale(-1f, 1f, (left + right) / 2f, 0f)
            drawFlatTrackLtr(
                canvas, fraction, left, right, top, bottom, trackHeight, corner, dotRadius
            )
            canvas.restore()
            return
        }
        drawFlatTrackLtr(
            canvas, fraction, left, right, top, bottom, trackHeight, corner, dotRadius
        )
    }

    private fun drawFlatTrackLtr(
        canvas: Canvas,
        fraction: Float,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
        trackHeight: Float,
        corner: Float,
        dotRadius: Float
    ) {
        val width = right - left
        val progressX = left + fraction * width
        val taperDistance = trackHeight * 3f
        val distanceToEnd = minOf(progressX - left, right - progressX)
        val gap = minOf(
            flatFullGapSize *
                (distanceToEnd / taperDistance).coerceIn(0f, 1f),
            width
        )
        // No minimum active width: at 0% there is no head at all, and
        // the round head (drawn below) grows gradually as progress
        // moves forward, instead of a full circle already sitting at
        // the start. The inactive segment starts after the head plus
        // the gap, so the two never overlap and the gap opens up
        // gradually behind the growing head.
        val activeEnd = (progressX - gap / 2f).coerceIn(left, right)
        val inactiveStart = maxOf(progressX + gap / 2f, activeEnd + gap)

        // The internal Slider is transparent in this style, so its own
        // disabled dimming never shows; dim the drawn track instead.
        val stateAlpha = if (isEnabled) 1f else DISABLED_ALPHA
        // Inactive segment, fading out over the last track-height so no
        // dark cap remains beside/behind the active segment at the end.
        if (inactiveStart < right) {
            val fade = ((right - progressX) / trackHeight).coerceIn(0f, 1f)
            flatPaint.color = flatColorWithAlpha(0.1f * fade * stateAlpha)
            drawFlatSegment(canvas, inactiveStart, right, top, bottom, trackHeight)
        }
        // End dot, drawn after the inactive segment but before (under)
        // the active segment (centre one corner size in from the end
        // edge, exactly where the Slider drew it), so it is visible on
        // the inactive track, then goes under the line and merges into
        // it as the active bar reaches the end. It uses the song colour
        // itself, following colour changes like the active segment.
        if (dotRadius > 0f) {
            flatPaint.color = flatColorWithAlpha(stateAlpha)
            canvas.drawCircle(
                right - corner,
                (top + bottom) / 2f,
                dotRadius,
                flatPaint
            )
        }
        // Active segment, anchored to the start edge. While it is
        // narrower than the track height it is a round head whose
        // diameter equals its width, growing gradually from nothing at
        // 0% to a full circle; from there it elongates into a bar.
        // Drawn last, so at the end it covers/merges over the dot.
        if (activeEnd > left) {
            flatPaint.color = flatColorWithAlpha(stateAlpha)
            val activeWidth = activeEnd - left
            if (activeWidth < trackHeight) {
                canvas.drawCircle(
                    left + activeWidth / 2f,
                    (top + bottom) / 2f,
                    activeWidth / 2f,
                    flatPaint
                )
            } else {
                drawFlatSegment(canvas, left, activeEnd, top, bottom, trackHeight)
            }
        }
    }

    private fun drawFlatSegment(
        canvas: Canvas,
        start: Float,
        end: Float,
        top: Float,
        bottom: Float,
        trackHeight: Float
    ) {
        // Cap the radius at half the segment width: wider segments are
        // pills with fully rounded ends, never a half-circle with a
        // clipped side. (Narrower than the track height is drawn as a
        // growing round head by the caller, not here.)
        val radius = minOf(trackHeight / 2f, (end - start) / 2f)
        flatRect.set(start, top, end, bottom)
        canvas.drawRoundRect(flatRect, radius, radius, flatPaint)
    }

    private fun onTrackingStarted() {
        isTrackingTouch = true
        dragStartValue = progressValue
        dragStartRangeMax = rangeMax
        dragCancelled = false
        listener?.onStartTrackingTouch(this)
        invalidate()
    }

    private fun setupInternalListener() {
        val view = internalView ?: return
        // Observe (never consume) touch cancellation: a panel gesture
        // intercepting the drag fires onStopTrackingTouch just like a
        // release, but must not commit the seek.
        view.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                dragCancelled = true
            }
            false
        }
        view.onFocusChangeListener = OnFocusChangeListener { _, _ -> invalidate() }
        // Normalise keyboard stepping to 1% of the range in every
        // style (the Material Slider's own increment differs from
        // the SeekBar's keyProgressIncrement).
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action != android.view.KeyEvent.ACTION_DOWN || !isEnabled) {
                return@setOnKeyListener false
            }
            val direction = when (keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                android.view.KeyEvent.KEYCODE_MINUS -> -1
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                android.view.KeyEvent.KEYCODE_PLUS -> 1
                else -> return@setOnKeyListener false
            }
            val step = (rangeLength / 100L).coerceAtLeast(1L)
            val target = (progressValue.toLong() + direction * step)
                .coerceIn(
                    minOf(rangeMin, rangeMax).toLong(),
                    maxOf(rangeMin, rangeMax).toLong()
                ).toInt()
            if (target != progressValue) {
                progressValue = target
                applyValueToInternal()
                updateStateDescription()
                listener?.onProgressChanged(this, target, true)
                lastCommittedValue = target
                listener?.onStopTrackingTouch(this)
                invalidate()
            }
            true
        }
        seekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                if (fromUser) {
                    progressValue = progress.coerceIn(
                        minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
                    )
                    updateStateDescription()
                }
                listener?.onProgressChanged(this@MusicSlider, progressValue, fromUser)
                if (!fromUser && progress != lastCommittedValue) {
                    // Same as the Slider path below: playback moved on
                    // from the last committed seek, so a later TalkBack
                    // seek landing on that same value is a real seek
                    // again, not the duplicate guarded against below.
                    // Without this the Squiggly path kept the stale
                    // value forever and silently ignored such seeks.
                    lastCommittedValue = null
                }
                if (fromUser && !isTrackingTouch) {
                    // TalkBack scroll on the SeekBar, like the Slider
                    // below, fires no onStopTrackingTouch; commit it
                    // (de-duplicated against touch/keyboard commits).
                    val changedValue = progressValue
                    post {
                        if (!isTrackingTouch && lastCommittedValue != changedValue) {
                            lastCommittedValue = changedValue
                            listener?.onStopTrackingTouch(this@MusicSlider)
                        }
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                onTrackingStarted()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onTrackingStopped()
            }
        })
        slider?.addOnChangeListener { _, internalValue, fromUser ->
            val mapped = fromInternalValue(internalValue)
            if (fromUser) {
                progressValue = mapped
                updateStateDescription()
            }
            if (style == ProgressBarStyle.Flat) invalidate()
            listener?.onProgressChanged(this, mapped, fromUser)
            if (!fromUser && mapped != lastCommittedValue) {
                // Playback moved on from the last committed seek, so a
                // later keyboard step landing on that same value is a
                // real seek again, not the duplicate guarded against
                // below.
                lastCommittedValue = null
            }
            if (fromUser && !isTrackingTouch) {
                // TalkBack scroll changes fire no onStopTrackingTouch
                // on the Material Slider (unlike SeekBar), so the seek
                // would never commit. Post the commit: if this was
                // actually the first change of a touch, tracking will
                // have started by the time it runs (or the touch
                // commit will already have covered this exact value),
                // and it is skipped. Keyboard steps commit directly
                // in the key listener and land on the same value.
                val changedValue = mapped
                post {
                    if (!isTrackingTouch && lastCommittedValue != changedValue) {
                        lastCommittedValue = changedValue
                        listener?.onStopTrackingTouch(this)
                    }
                }
            }
        }
        slider?.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                onTrackingStarted()
            }

            override fun onStopTrackingTouch(slider: Slider) {
                onTrackingStopped()
            }
        })
    }

    private fun onTrackingStopped() {
        isTrackingTouch = false
        // Capture the pending style before notifying: if the listener
        // itself changes the style while handling the seek, that
        // newer request wins over the one queued mid-drag.
        val queuedStyle = pendingStyle
        pendingStyle = null
        if (dragCancelled) {
            // Cancelled/invalidated drag: restore the pre-drag
            // position and commit nothing.
            dragCancelled = false
            progressValue = dragStartValue.coerceIn(
                minOf(rangeMin, rangeMax), maxOf(rangeMin, rangeMax)
            )
            applyValueToInternal()
            updateStateDescription()
        } else {
            lastCommittedValue = progressValue
            // Seek first, while the dragged value is still current,
            // then apply any style change requested mid-drag.
            listener?.onStopTrackingTouch(this)
        }
        invalidate()
        if (queuedStyle != null && queuedStyle != style) {
            setProgressBarStyle(queuedStyle)
        }
    }

    interface Listener {
        fun onProgressChanged(slider: MusicSlider, progress: Int, fromUser: Boolean)
        fun onStartTrackingTouch(slider: MusicSlider)
        fun onStopTrackingTouch(slider: MusicSlider)
    }

    private companion object {
        // Shared instead of allocating a new list on every inflate/attach.
        val TRANSPARENT_TINT: ColorStateList =
            ColorStateList.valueOf(Color.TRANSPARENT)

        // Material disabled-state opacity, for the Flat track and the
        // Squiggly thumb (the Default Slider dims itself).
        const val DISABLED_ALPHA = 0.38f
        const val DISABLED_ALPHA_INT = 97 // 0.38 * 255

        // Cap for the internal Slider units, safely below Float's
        // exact-integer limit (2^24) so long media stays precise.
        const val MAX_INTERNAL_UNITS = 10_000_000L

        const val KEY_SUPER_STATE = "musicSlider.superState"
        const val KEY_STYLE = "musicSlider.style"
        const val KEY_PENDING_STYLE = "musicSlider.pendingStyle"
        const val KEY_MIN = "musicSlider.min"
        const val KEY_MAX = "musicSlider.max"
        const val KEY_PROGRESS = "musicSlider.progress"
        const val KEY_COLOR = "musicSlider.color"
        const val KEY_HAS_COLOR = "musicSlider.hasColor"
        const val KEY_ANIMATE = "musicSlider.animate"
        const val KEY_PHASE = "musicSlider.phase"
        const val KEY_HAS_LABEL = "musicSlider.hasLabel"
        const val KEY_LABEL = "musicSlider.label"
    }
}
