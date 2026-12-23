package com.mardous.booming.ui.component.views

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.TypedArray
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.core.content.withStyledAttributes
import com.google.android.material.slider.Slider
import com.mardous.booming.R
import com.mardous.booming.core.model.player.ProgressBarStyle
import com.mardous.booming.extensions.resources.applyColor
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

    // Full (middle-of-track) thumb/track gap for the Flat style, read from
    // the layout. Near the ends the gap is tapered to 0, see
    // updateFlatThumbTrackGap().
    private var flatFullGapSize = 0

    // Style requested while the user is dragging; applied on release so the
    // internal view is never swapped out from under an active touch (which
    // would leave isTrackingTouch stuck on and freeze progress updates).
    private var pendingStyle: ProgressBarStyle? = null

    // Last known state while detached, so re-attaching restores the position
    // instead of resetting to 0 even if no new progress update arrives.
    private var detachedState: ProgressViewState? = null

    var isTrackingTouch: Boolean = false
        private set

    var currentColor: Int
        set(value) {
            if (internalView == null) {
                // Colour animation may keep running while detached; remember
                // the latest colour so it is restored on re-attach.
                detachedState = (detachedState ?: ProgressViewState.from(this))
                    .apply { currentColor = value }
                return
            }
            seekBar?.applyColor(value)
            slider?.applyColor(value)
            if (style == ProgressBarStyle.Flat) {
                // Flat mimics LinearProgressIndicator: no visible thumb,
                // so the middle gap stays empty. applyColor() re-tints the
                // thumb, so clear it again here.
                slider?.thumbTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            }
        }
        get() = seekBar?.progressTintList?.defaultColor
            ?: slider?.trackActiveTintList?.defaultColor
            ?: detachedState?.currentColor
            ?: Color.TRANSPARENT

    var animateSquigglyProgress: Boolean
        get() = (seekBar?.progressDrawable as? SquigglyProgress)?.animate == true
        set(value) {
            (seekBar?.progressDrawable as? SquigglyProgress)?.animate = value
        }

    var valueFrom: Int
        set(valueFrom) {
            if (internalView == null) {
                detachedState = (detachedState ?: ProgressViewState.from(this))
                    .apply { min = valueFrom }
                return
            }
            seekBar?.min = valueFrom
            slider?.valueFrom = valueFrom.toFloat()
            updateFlatThumbTrackGap()
        }
        get() = seekBar?.min ?: slider?.valueFrom?.toInt() ?: detachedState?.min ?: 0

    var valueTo: Int
        set(valueTo) {
            if (internalView == null) {
                detachedState = (detachedState ?: ProgressViewState.from(this))
                    .apply { max = valueTo }
                return
            }
            seekBar?.max = valueTo
            slider?.valueTo = valueTo.toFloat().coerceAtLeast(1f)
            updateFlatThumbTrackGap()
        }
        get() = seekBar?.max ?: slider?.valueTo?.toInt() ?: detachedState?.max ?: 0

    var value: Int
        set(value) {
            if (internalView == null) {
                detachedState = (detachedState ?: ProgressViewState.from(this))
                    .apply { progress = value }
                return
            }
            seekBar?.progress = value
            slider?.let { slider ->
                slider.value = value.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
            }
            updateFlatThumbTrackGap()
        }
        get() = seekBar?.progress ?: slider?.value?.toInt() ?: detachedState?.progress ?: 0

    init {
        context.withStyledAttributes(attrs, R.styleable.MusicSlider) {
            thumbHeight = getDimensionPixelSize(R.styleable.MusicSlider_musicSliderThumbHeight, -1)
            trackHeight = getDimensionPixelSize(R.styleable.MusicSlider_musicSliderTrackHeight, -1)
            style = if (getBoolean(R.styleable.MusicSlider_squigglyStyle, false)) {
                ProgressBarStyle.Squiggly
            } else {
                Preferences.progressBarStyle
            }
            inflateSliderView(
                style = style,
                previousState = ProgressViewState.from(this)
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (internalView == null) {
            val state = detachedState
            detachedState = null
            inflateSliderView(style, state)
        }
        if (style == ProgressBarStyle.Flat) {
            slider?.thumbTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            updateFlatThumbTrackGap()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The end taper is measured in pixels, so it depends on the width;
        // before first layout the width is 0 and the gap stays full.
        updateFlatThumbTrackGap()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        detachedState = detachInternalView()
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
        val previousState = detachInternalView()
        detachedState = null
        inflateSliderView(style, previousState)
    }

    private fun detachInternalView(): ProgressViewState {
        if (internalView == null) {
            return detachedState ?: ProgressViewState.from(this)
        }
        val state = ProgressViewState.from(this)
        isTrackingTouch = false
        removeAllViews()
        slider?.clearOnChangeListeners()
        slider?.clearOnSliderTouchListeners()
        seekBar?.setOnSeekBarChangeListener(null)
        internalView = null
        return state
    }

    private fun inflateSliderView(style: ProgressBarStyle, previousState: ProgressViewState?) {
        this.style = style
        val layoutRes = when (style) {
            ProgressBarStyle.Squiggly -> R.layout.music_squiggly_slider
            ProgressBarStyle.Flat -> R.layout.music_flat_progress_slider
            ProgressBarStyle.Default -> R.layout.music_progress_slider
        }
        internalView = LayoutInflater.from(context).inflate(layoutRes, this, false)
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
                    it.thumbTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    flatFullGapSize = it.thumbTrackGapSize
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
        if (previousState != null) {
            this.valueFrom = previousState.min
            this.valueTo = previousState.max
            this.value = previousState.progress
            if (previousState.currentColor != Color.TRANSPARENT) {
                this.currentColor = previousState.currentColor
            }
        }
        addView(internalView)
        setupInternalListener()
        updateFlatThumbTrackGap()
    }

    /**
     * Flat style only: taper the thumb/track gap to 0 at both ends of the
     * track, like a Material 3 LinearProgressIndicator.
     *
     * The Slider cuts the gap symmetrically around the (invisible) thumb, so
     * with a constant gap the bar starts with an empty hole before the
     * inactive track and, at the end, the active track stops one gap short
     * of the end dot. Tapering the gap over the last track-height of travel
     * at each end makes the active bar grow from the left edge at the start
     * and reach the dot at the end, while the middle of the track keeps the
     * full gap between the active and inactive segments.
     */
    private fun updateFlatThumbTrackGap() {
        if (style != ProgressBarStyle.Flat) return
        val slider = slider ?: return
        if (flatFullGapSize <= 0) return
        // The internal Slider is match_parent, so this view's width is the
        // track width; it is already set in onSizeChanged, before the child
        // has been laid out with its new width.
        val trackWidth = if (width > 0) width else slider.width
        if (trackWidth <= 0) return
        val range = slider.valueTo - slider.valueFrom
        if (range <= 0f) return
        val fraction = ((slider.value - slider.valueFrom) / range).coerceIn(0f, 1f)
        // Distance from the thumb to the nearer end, in pixels. The Slider
        // insets the track by its own side padding, so this slightly
        // overestimates the travel; that only finishes the taper a little
        // earlier, it does not change the end positions.
        val distanceToEnd = minOf(fraction, 1f - fraction) * trackWidth
        val taperDistance = slider.trackHeight.toFloat().coerceAtLeast(1f)
        val gap = (flatFullGapSize * (distanceToEnd / taperDistance).coerceIn(0f, 1f)).toInt()
        if (slider.thumbTrackGapSize != gap) {
            slider.thumbTrackGapSize = gap
        }
    }

    private fun setupInternalListener() {
        seekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                listener?.onProgressChanged(this@MusicSlider, progress, fromUser)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isTrackingTouch = true
                listener?.onStartTrackingTouch(this@MusicSlider)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onTrackingStopped()
            }
        })
        slider?.addOnChangeListener { slider, value, fromUser ->
            updateFlatThumbTrackGap()
            listener?.onProgressChanged(this, value.toInt(), fromUser)
        }
        slider?.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isTrackingTouch = true
                listener?.onStartTrackingTouch(this@MusicSlider)
            }

            override fun onStopTrackingTouch(slider: Slider) {
                onTrackingStopped()
            }
        })
    }

    private fun onTrackingStopped() {
        isTrackingTouch = false
        // Seek first, while the dragged view/value are still current,
        // then apply any style change requested mid-drag.
        listener?.onStopTrackingTouch(this)
        // The Slider restores the gap it saved when the drag started,
        // which is stale if the drag ended near an end of the track.
        updateFlatThumbTrackGap()
        pendingStyle?.let { style ->
            pendingStyle = null
            setProgressBarStyle(style)
        }
    }

    interface Listener {
        fun onProgressChanged(slider: MusicSlider, progress: Int, fromUser: Boolean)
        fun onStartTrackingTouch(slider: MusicSlider)
        fun onStopTrackingTouch(slider: MusicSlider)
    }

    private class ProgressViewState(
        var max: Int,
        var min: Int,
        var progress: Int,
        var currentColor: Int = Color.TRANSPARENT
    ) {
        companion object {
            fun from(slider: MusicSlider) = ProgressViewState(
                max = slider.valueTo,
                min = slider.valueFrom,
                progress = slider.value,
                currentColor = slider.currentColor
            )

            fun from(a: TypedArray) = ProgressViewState(
                max = a.getInt(R.styleable.MusicSlider_android_max, 100),
                min = a.getInt(R.styleable.MusicSlider_android_min, 0),
                progress = a.getInt(R.styleable.MusicSlider_android_progress, 0)
            )
        }
    }
}
