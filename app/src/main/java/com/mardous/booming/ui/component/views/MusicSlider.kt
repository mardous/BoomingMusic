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

    var isTrackingTouch: Boolean = false
        private set

    var currentColor: Int
        set(value) {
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
            ?: Color.TRANSPARENT

    var animateSquigglyProgress: Boolean
        get() = (seekBar?.progressDrawable as? SquigglyProgress)?.animate == true
        set(value) {
            (seekBar?.progressDrawable as? SquigglyProgress)?.animate = value
        }

    var valueFrom: Int
        set(valueFrom) {
            seekBar?.min = valueFrom
            slider?.valueFrom = valueFrom.toFloat()
        }
        get() = seekBar?.min ?: slider?.valueFrom?.toInt() ?: 0

    var valueTo: Int
        set(valueTo) {
            seekBar?.max = valueTo
            slider?.valueTo = valueTo.toFloat().coerceAtLeast(1f)
        }
        get() = seekBar?.max ?: slider?.valueTo?.toInt() ?: 0

    var value: Int
        set(value) {
            seekBar?.progress = value
            slider?.let { slider ->
                slider.value = value.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
            }
        }
        get() = seekBar?.progress ?: slider?.value?.toInt() ?: 0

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
            inflateSliderView(style, null)
        }
        if (style == ProgressBarStyle.Flat) {
            slider?.thumbTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        detachInternalView()
    }

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun setProgressBarStyle(style: ProgressBarStyle) {
        if (style != this.style) {
            val previousState = detachInternalView()
            inflateSliderView(style, previousState)
        }
        this.style = style
    }

    private fun detachInternalView(): ProgressViewState {
        val state = ProgressViewState.from(this)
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
                    it.tag = TAG_FLAT_STYLE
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
                isTrackingTouch = false
                listener?.onStopTrackingTouch(this@MusicSlider)
            }
        })
        slider?.addOnChangeListener { slider, value, fromUser ->
            listener?.onProgressChanged(this, value.toInt(), fromUser)
        }
        slider?.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isTrackingTouch = true
                listener?.onStartTrackingTouch(this@MusicSlider)
            }

            override fun onStopTrackingTouch(slider: Slider) {
                isTrackingTouch = false
                listener?.onStopTrackingTouch(this@MusicSlider)
            }
        })
    }

    companion object {
        const val TAG_FLAT_STYLE = "flat_progress_bar_style"
    }

    interface Listener {
        fun onProgressChanged(slider: MusicSlider, progress: Int, fromUser: Boolean)
        fun onStartTrackingTouch(slider: MusicSlider)
        fun onStopTrackingTouch(slider: MusicSlider)
    }

    private class ProgressViewState(
        val max: Int,
        val min: Int,
        val progress: Int,
        val currentColor: Int = Color.TRANSPARENT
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
