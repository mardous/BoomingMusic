package com.mardous.booming.ui.component.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.annotation.ColorInt
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Small animated equalizer bars shown on the currently playing song row.
 *
 * Playing: bars animate. Not playing (paused, buffering, or the
 * song-change transition before audio actually starts): the bars
 * settle to all-small uniform bars instead of freezing in place at
 * arbitrary heights, which looked like a freeze/stutter on song
 * change. When playback starts they grow back smoothly from the
 * small bars. Hidden rows never animate: the animators only run
 * while the view is attached and visible.
 */
class PlayingEqBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Fallback blue (#55B7FE); bind overrides this with
        // the resolved highlight color before the row is drawn.
        color = 0xFF55B7FE.toInt()
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    private var phase = 0f
    private var phaseAnimator: ValueAnimator? = null

    // 0 = all bars small, 1 = full animation height. Ramping this
    // instead of cancelling the phase animator in place is what
    // removes the freeze: stopping shrinks every bar to the same
    // small height, starting grows them back from there.
    private var activity = 0f
    private var activityAnimator: ValueAnimator? = null
    private var activityTarget = 0f

    var isAnimating: Boolean = false
        set(value) {
            field = value
            // Even a same-value set re-checks the animators: a row
            // rebound after detach/recycle must not keep a stale
            // mid-height freeze. updateAnimator() is a no-op when
            // everything already matches the target.
            updateAnimator()
        }

    /**
     * Stop and settle to all-small bars. Adapters call this
     * explicitly (each in its own bind code) for paused /
     * buffering / song-change rows.
     */
    fun showSmallBars() {
        isAnimating = false
    }

    fun setBarsColor(@ColorInt color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidate()
        }
    }

    private fun updateAnimator() {
        if (!isAttachedToWindow || visibility != VISIBLE) {
            // Hidden/detached: cancel everything and snap to the
            // target, so a recycled or re-shown row never paints
            // bars frozen at a mid-animation height.
            stopAnimators()
            activity = if (isAnimating) 1f else 0f
            activityTarget = activity
            return
        }
        if (isAnimating) {
            startPhaseAnimator()
            animateActivityTo(1f)
        } else if (activity > 0f) {
            // Keep the phase running while the bars shrink to
            // small; animateActivityTo stops it once settled.
            startPhaseAnimator()
            animateActivityTo(0f)
        } else {
            stopAnimators()
            activityTarget = 0f
        }
        invalidate()
    }

    private fun startPhaseAnimator() {
        if (phaseAnimator != null) return
        // Start from the retained phase (not 0) so resuming does
        // not snap the bar pattern; sin() is 2pi-periodic, so the
        // repeat loop is seamless from any start phase.
        val startPhase = phase
        phaseAnimator = ValueAnimator.ofFloat(
            startPhase, startPhase + (2 * PI).toFloat()
        ).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = (it.animatedValue as Float) % (2 * PI).toFloat()
                invalidate()
            }
            start()
        }
    }

    private fun animateActivityTo(target: Float) {
        if (activity == target) {
            activityTarget = target
            if (target == 0f) stopAnimators()
            return
        }
        if (activityAnimator != null && activityTarget == target) return
        activityTarget = target
        activityAnimator?.cancel()
        activityAnimator = ValueAnimator.ofFloat(activity, target).apply {
            duration = (220f * abs(target - activity)).toLong().coerceAtLeast(1L)
            // Same easing/duration as the Compose EQ bars
            // (Queue/Lyrics), so every place settles alike.
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                activity = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (activityAnimator === animation) {
                        activityAnimator = null
                    }
                    // Settled at small bars: phase no longer
                    // needed until playback starts again. A
                    // cancel that retargets to 1 restarts the
                    // phase animator after this, in
                    // animateActivityTo, so cancelling here is
                    // safe.
                    if (activity == 0f && !isAnimating) {
                        phaseAnimator?.cancel()
                        phaseAnimator = null
                    }
                }
            })
            start()
        }
        // The cancel above may have stopped the phase animator
        // via its end listener; make sure it runs while activity
        // is ramping in either direction.
        if (isAnimating || activity > 0f) {
            startPhaseAnimator()
        }
    }

    private fun stopAnimators() {
        activityAnimator?.cancel()
        activityAnimator = null
        phaseAnimator?.cancel()
        phaseAnimator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimator()
    }

    override fun onDetachedFromWindow() {
        stopAnimators()
        activity = if (isAnimating) 1f else 0f
        activityTarget = activity
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            stopAnimators()
            activity = if (isAnimating) 1f else 0f
            activityTarget = activity
        } else {
            updateAnimator()
        }
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        updateAnimator()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val barCount = 4
        val gap = width * 0.09f
        val barWidth = (width - gap * (barCount - 1)) / barCount
        if (barWidth <= 0f || height <= 0) return
        val radius = barWidth / 2f
        for (i in 0 until barCount) {
            // Same frequency per bar (phase offset only) so the
            // 0..2pi loop repeats seamlessly without a snap.
            val wave = (sin(phase + i * 1.1f) + 1f) / 2f
            val animatedFraction = 0.25f + 0.75f * wave * wave
            // activity 0 -> every bar exactly SMALL_FRACTION
            // (all small, never zero, never frozen mid-height).
            val fraction = SMALL_FRACTION +
                (animatedFraction - SMALL_FRACTION) * activity
            val barHeight = height * fraction
            val left = i * (barWidth + gap)
            val top = (height - barHeight) / 2f
            rect.set(left, top, left + barWidth, top + barHeight)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }

    private companion object {
        const val SMALL_FRACTION = 0.20f
    }
}
