package com.mardous.booming.ui.component.views

/*
 * Copyright (C) 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import com.mardous.booming.extensions.resources.withAlpha

private const val TWO_PI = (Math.PI * 2f).toFloat()

// Inactive-track opacity, matching the Flat/Default styles (10%)
// so switching styles does not change the track darkness.
@VisibleForTesting
internal const val DISABLED_ALPHA = 26

// Opacity multiplier for the whole drawable in the disabled state
// (Material disabled-state opacity), on top of the inactive track's
// own DISABLED_ALPHA.
private const val DISABLED_STATE_ALPHA = 0.38f

// Longest frame step the wave phase will advance in one draw, so
// returning from hidden/detached (or a long frame) does not make the
// wave jump by the whole time away.
private const val MAX_PHASE_STEP_MS = 250L

class SquigglyProgress : Drawable() {

    private val wavePaint = Paint()
    private val linePaint = Paint()
    private val path = Path()
    private var heightFraction = 1f
    private var heightAnimator: ValueAnimator? = null

    // Wave phase, readable/writable so MusicSlider can hand it to the
    // next drawable instead of the wave jumping to phase 0 on style
    // switch / panel reopen.
    var phaseOffset = 0f
    private var lastFrameTime = -1L

    // Colour inputs kept separately so alpha/tint/state changes can
    // recompute the paint colours without losing each other (reading
    // them back from the paints conflated tint alpha with drawable
    // alpha and made a transparent tint render opaque).
    private var tintColor: Int = Color.BLACK
    private var drawableAlpha: Int = 255
    private var stateEnabled: Boolean = true

    /* distance over which amplitude drops to zero, measured in wavelengths */
    private val transitionPeriods = 1.5f

    // Horizontal length of the sine wave. Guarded positive: a zero
    // or negative wavelength would make the draw loop below never
    // advance (hang/ANR).
    var waveLength = 55f
        set(value) {
            field = value.coerceAtLeast(1f)
        }

    // Height of each peak of the sine wave
    var lineAmplitude = 6f
        set(value) {
            field = value.coerceAtLeast(0f)
        }

    // Line speed in px per second
    var phaseSpeed = 16f
        set(value) {
            field = value.coerceAtLeast(0f)
        }

    // Progress stroke width, both for wave and solid line
    var strokeWidth = 8f
        set(value) {
            val coerced = value.coerceAtLeast(0f)
            if (field == coerced) {
                return
            }
            field = coerced
            wavePaint.strokeWidth = coerced
            linePaint.strokeWidth = coerced
        }

    // Enables a transition region where the amplitude
    // of the wave is reduced linearly across it.
    var transitionEnabled = true
        set(value) {
            field = value
            invalidateSelf()
        }

    init {
        wavePaint.strokeCap = Paint.Cap.ROUND
        linePaint.strokeCap = Paint.Cap.ROUND
        wavePaint.strokeWidth = strokeWidth
        linePaint.strokeWidth = strokeWidth
        linePaint.style = Paint.Style.STROKE
        wavePaint.style = Paint.Style.STROKE
        updateColors()
    }

    private var animateState: Boolean = true

    var animate: Boolean
        get() = animateState
        set(value) {
            if (animateState == value) {
                return
            }
            animateState = value
            if (animateState) {
                lastFrameTime = SystemClock.uptimeMillis()
            }
            heightAnimator?.cancel()
            if (!isVisible) {
                // Nobody can see the transition; snap instead of running
                // an animator for a hidden drawable.
                heightAnimator = null
                heightFraction = if (animateState) 1f else 0f
                return
            }
            heightAnimator =
                ValueAnimator.ofFloat(heightFraction, if (animate) 1f else 0f).apply {
                    if (animate) {
                        startDelay = 60
                        duration = 800
                    } else {
                        duration = 550
                    }
                    addUpdateListener {
                        heightFraction = it.animatedValue as Float
                        invalidateSelf()
                    }
                    addListener(
                        object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                heightAnimator = null
                            }
                        }
                    )
                    start()
                }
        }

    /**
     * Set the wave state without the grow/flatten transition, for
     * restoring state into a freshly inflated drawable: this drawable
     * defaults to a full-height wave, so restoring a paused state
     * through [animate] would visibly flatten over 550ms even though
     * nothing was playing. Play/pause changes keep using [animate]
     * and still transition.
     */
    fun setAnimateImmediately(value: Boolean) {
        heightAnimator?.cancel()
        heightAnimator = null
        animateState = value
        heightFraction = if (value) 1f else 0f
        if (value) {
            lastFrameTime = SystemClock.uptimeMillis()
        }
        invalidateSelf()
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) {
            // Don't keep the grow/flatten animator running (or leave the
            // wave stuck mid-height) while hidden/detached; snap to the
            // target height so it is correct when shown again.
            heightAnimator?.cancel()
            heightAnimator = null
            heightFraction = if (animateState) 1f else 0f
        } else {
            // Restart the phase clock so the wave does not jump by the
            // time spent hidden.
            lastFrameTime = SystemClock.uptimeMillis()
        }
        return changed
    }

    override fun draw(canvas: Canvas) {
        if (!isVisible) {
            return
        }
        if (animate) {
            invalidateSelf()
            val now = SystemClock.uptimeMillis()
            val elapsedMs = if (lastFrameTime < 0L) {
                0L
            } else {
                (now - lastFrameTime).coerceIn(0L, MAX_PHASE_STEP_MS)
            }
            phaseOffset += elapsedMs / 1000f * phaseSpeed
            phaseOffset %= waveLength
            lastFrameTime = now
        }

        val progress = (level / 10_000f).coerceIn(0f, 1f)
        val boundsWidth = bounds.width().toFloat()
        if (boundsWidth <= 0f || bounds.height() <= 0) {
            return
        }
        // The transition region must fit inside the bar; on a very
        // narrow bar (split-screen) it is capped to the width so the
        // wave endpoint never leaves the bounds.
        val transitionLength = minOf(transitionPeriods * waveLength, boundsWidth)
        var totalWidth = boundsWidth
        if (transitionEnabled) {
            totalWidth -= transitionLength
        }
        totalWidth = totalWidth.coerceAtLeast(0f)
        val totalProgressPx = boundsWidth * progress
        val waveProgressPx = totalWidth * progress

        if (heightFraction <= 0f || lineAmplitude <= 0f) {
            // Paused/flat: two straight segments, no path building.
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.centerY().toFloat())
            if (totalProgressPx > 0f) {
                canvas.drawLine(0f, 0f, totalProgressPx, 0f, wavePaint)
            }
            if (totalProgressPx < boundsWidth) {
                canvas.drawLine(totalProgressPx, 0f, boundsWidth, 0f, linePaint)
            }
            canvas.restore()
            return
        }

        // Build Wiggly Path
        val waveStart = -phaseOffset - waveLength / 2f
        val waveEnd = if (transitionEnabled) bounds.width().toFloat() else waveProgressPx

        // helper function, computes amplitude for wave segment
        val computeAmplitude: (Float, Float) -> Float = { x, sign ->
            if (transitionEnabled) {
                val length = transitionLength
                val coeff =
                    lerpInvSat(waveProgressPx + length / 2f, waveProgressPx - length / 2f, x)
                sign * heightFraction * lineAmplitude * coeff
            } else {
                sign * heightFraction * lineAmplitude
            }
        }

        // Reset path object to the start
        path.rewind()
        path.moveTo(waveStart, 0f)

        // Build the wave, incrementing by half the wavelength each time
        var currentX = waveStart
        var waveSign = 1.2f
        var currentAmp = computeAmplitude(currentX, waveSign)
        val dist = waveLength / 2f
        while (currentX < waveEnd) {
            waveSign = -waveSign
            val nextX = currentX + dist
            val midX = currentX + dist / 2
            val nextAmp = computeAmplitude(nextX, waveSign)
            path.cubicTo(midX, currentAmp, midX, nextAmp, nextX, nextAmp)
            currentAmp = nextAmp
            currentX = nextX
        }

        // translate to the start position of the progress bar for all draw commands
        val clipTop = lineAmplitude + strokeWidth
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.centerY().toFloat())

        // Draw path up to progress position
        canvas.save()
        canvas.clipRect(0f, -1f * clipTop, totalProgressPx, clipTop)
        canvas.drawPath(path, wavePaint)
        canvas.restore()

        if (transitionEnabled) {
            // If there's a smooth transition, we draw the rest of the
            // path in a different color (using different clip params)
            canvas.save()
            canvas.clipRect(totalProgressPx, -1f * clipTop, bounds.width().toFloat(), clipTop)
            canvas.drawPath(path, linePaint)
            canvas.restore()
        } else {
            // No transition, just draw a flat line to the end of the region.
            // The discontinuity is hidden by the progress bar thumb shape.
            canvas.drawLine(totalProgressPx, 0f, totalWidth, 0f, linePaint)
        }

        canvas.restore()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int {
        return PixelFormat.TRANSLUCENT
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        wavePaint.colorFilter = colorFilter
        linePaint.colorFilter = colorFilter
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha.coerceIn(0, 255)
        updateColors()
    }

    override fun getAlpha(): Int {
        return drawableAlpha
    }

    override fun setTint(tintColor: Int) {
        this.tintColor = tintColor
        updateColors()
    }

    override fun onLevelChange(level: Int): Boolean {
        // Progress moved; redraw even when the wave is not animating.
        return true
    }

    override fun setTintList(tint: ColorStateList?) {
        // A null tint list clears the tint back to the default
        // instead of leaving the previous colour in place.
        tintColor = tint?.defaultColor ?: Color.BLACK
        updateColors()
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        // The SeekBar forwards its drawable state here; dim the wave
        // and inactive track when disabled, like the other styles.
        val enabled = android.R.attr.state_enabled in state
        if (enabled == stateEnabled) {
            return false
        }
        stateEnabled = enabled
        updateColors()
        return true
    }

    private fun updateColors() {
        // Multiply every alpha factor (tint's own alpha, drawable alpha,
        // disabled state) instead of replacing it, so a translucent or
        // transparent tint does not come back opaque.
        val stateAlpha = if (stateEnabled) 1f else DISABLED_STATE_ALPHA
        val baseAlpha = Color.alpha(tintColor) / 255f *
            (drawableAlpha / 255f) * stateAlpha
        wavePaint.color = tintColor.withAlpha(baseAlpha)
        linePaint.color = tintColor.withAlpha(baseAlpha * DISABLED_ALPHA / 255f)
        invalidateSelf()
    }

    fun constrain(amount: Float, low: Float, high: Float): Float {
        return if (amount < low) low else if (amount > high) high else amount
    }

    private fun lerpInv(a: Float, b: Float, value: Float): Float {
        return if (a != b) (value - a) / (b - a) else 0.0f
    }

    /** Returns the single argument constrained between [0.0, 1.0].  */
    fun saturate(value: Float): Float {
        return constrain(value, 0.0f, 1.0f)
    }

    /** Returns the saturated (constrained between [0, 1]) result of [.lerpInv].  */
    fun lerpInvSat(a: Float, b: Float, value: Float): Float {
        return saturate(lerpInv(a, b, value))
    }
}