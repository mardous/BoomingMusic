package com.mardous.booming.ui.component.views

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.TypedArray
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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

    // End dot colour, captured from the Slider's inactive tick tint
    // before it is made transparent; drawFlatTrack redraws the dot
    // under the active segment so the bar merges over it at the end.
    private var flatDotColor: Int = Color.TRANSPARENT

    private val flatPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flatRect = RectF()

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
            if (style == ProgressBarStyle.Flat) {
                flatColor = value
                applyFlatTransparency()
                invalidate()
            } else {
                seekBar?.applyColor(value)
                slider?.applyColor(value)
            }
        }
        get() = if (style == ProgressBarStyle.Flat && flatColor != Color.TRANSPARENT) {
            flatColor
        } else {
            seekBar?.progressTintList?.defaultColor
                ?: slider?.trackActiveTintList?.defaultColor
                ?: detachedState?.currentColor
                ?: Color.TRANSPARENT
        }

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
            if (style == ProgressBarStyle.Flat) invalidate()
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
            if (style == ProgressBarStyle.Flat) invalidate()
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
            if (style == ProgressBarStyle.Flat) invalidate()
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
            applyFlatTransparency()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (style == ProgressBarStyle.Flat) invalidate()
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
        // No touch dot while sliding, in any style: the Slider draws a
        // halo/ripple circle around the thumb on touch (haloRadius 0dp in
        // the layout alone still showed it, as the circle comes from the
        // Slider's ripple background), and the squiggly SeekBar's style
        // background ripples the same way. Remove the background and make
        // the halo transparent with zero radius so nothing is drawn.
        slider?.let {
            it.haloRadius = 0
            it.haloTintList = ColorStateList.valueOf(Color.TRANSPARENT)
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
                    if (flatColor == Color.TRANSPARENT) {
                        flatColor = it.trackActiveTintList?.defaultColor
                            ?: Color.TRANSPARENT
                    }
                    if (flatDotColor == Color.TRANSPARENT) {
                        flatDotColor = it.tickInactiveTintList?.defaultColor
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
        if (style == ProgressBarStyle.Flat) invalidate()
    }

    /**
     * Keep the internal Slider invisible in Flat style: the track and its
     * end dot are drawn by [drawFlatTrack], the dot under the active
     * segment so the bar merges over it at the end.
     */
    private fun applyFlatTransparency() {
        val transparent = ColorStateList.valueOf(Color.TRANSPARENT)
        slider?.let {
            it.thumbTintList = transparent
            it.trackActiveTintList = transparent
            it.trackInactiveTintList = transparent
            // The end dot is redrawn under the active segment by
            // drawFlatTrack; hide the Slider's own so there is never a
            // double/ghost dot.
            it.tickActiveTintList = transparent
            it.tickInactiveTintList = transparent
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (style == ProgressBarStyle.Flat) {
            drawFlatTrack(canvas)
        }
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
        val dotRadius = slider.trackStopIndicatorSize / 2f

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
        val gap = flatFullGapSize *
            (distanceToEnd / taperDistance).coerceIn(0f, 1f)
        // No minimum active width: at 0% there is no head at all, and
        // the round head (drawn below) grows gradually as progress
        // moves forward, instead of a full circle already sitting at
        // the start. The inactive segment starts after the head plus
        // the gap, so the two never overlap and the gap opens up
        // gradually behind the growing head.
        val activeEnd = (progressX - gap / 2f).coerceIn(left, right)
        val inactiveStart = maxOf(progressX + gap / 2f, activeEnd + gap)

        // Inactive segment, fading out over the last track-height so no
        // dark cap remains beside/behind the active segment at the end.
        if (inactiveStart < right) {
            val fade = ((right - progressX) / trackHeight).coerceIn(0f, 1f)
            flatPaint.color = flatColor.withAlpha(0.1f * fade)
            drawFlatSegment(canvas, inactiveStart, right, top, bottom, trackHeight)
        }
        // End dot, drawn after the inactive segment but before (under)
        // the active segment (centre one corner size in from the end
        // edge, exactly where the Slider drew it), so it is visible on
        // the inactive track, then goes under the line and merges into
        // it as the active bar reaches the end.
        if (dotRadius > 0f) {
            flatPaint.color = if (flatDotColor != Color.TRANSPARENT) {
                flatDotColor
            } else {
                flatColor
            }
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
            flatPaint.color = flatColor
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
            if (style == ProgressBarStyle.Flat) invalidate()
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
        if (style == ProgressBarStyle.Flat) invalidate()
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
