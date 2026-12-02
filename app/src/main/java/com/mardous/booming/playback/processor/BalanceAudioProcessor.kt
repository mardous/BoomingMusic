package com.mardous.booming.playback.processor

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp

/**
 * Applies a left/right balance by attenuating each channel independently.
 *
 * The processor intentionally only attenuates (gain range 0..1), matching the app's balance
 * state: a balance control should not add gain and risk clipping. PCM conversion is delegated to
 * [ByteUtils], which supports the linear encodings Media3 can deliver.
 *
 * Channel handling:
 * - mono: the average of both gains is applied.
 * - stereo: left and right gains are applied per channel.
 * - more than two channels: gains are applied to the first two channels (front left/right);
 *   the remaining channels are passed through unchanged.
 *
 * Unsupported encodings make the processor inactive instead of throwing, so an unexpected
 * format cannot break playback just because balance is in the chain.
 */
@OptIn(UnstableApi::class)
class BalanceAudioProcessor(
    leftGain: Float = 1.0f,
    rightGain: Float = 1.0f
) : BaseAudioProcessor() {

    @Volatile
    private var targetLeftGain = sanitizeGain(leftGain)

    @Volatile
    private var targetRightGain = sanitizeGain(rightGain)

    // These fields are only touched from the audio thread (configure/flush/queueInput).
    private var currentLeftGain = targetLeftGain
    private var currentRightGain = targetRightGain
    private var currentMonoGain = (targetLeftGain + targetRightGain) * 0.5f
    private var rampCoefficient = 1.0f

    /**
     * Updates the target gains. The audio thread ramps towards them over a few milliseconds
     * instead of applying an abrupt step, which avoids clicks/zipper noise while dragging the
     * balance slider.
     */
    fun setBalance(left: Float, right: Float) {
        targetLeftGain = sanitizeGain(left)
        targetRightGain = sanitizeGain(right)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount <= 0 ||
            inputAudioFormat.bytesPerFrame <= 0 ||
            !ByteUtils.isSupportedEncoding(inputAudioFormat.encoding)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val channelCount = inputAudioFormat.channelCount
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        val encoding = inputAudioFormat.encoding
        if (channelCount <= 0 ||
            bytesPerFrame <= 0 ||
            !ByteUtils.isSupportedEncoding(encoding)
        ) {
            copyThrough(inputBuffer, remaining)
            return
        }

        val targetLeft = targetLeftGain
        val targetRight = targetRightGain

        // Unity gain is the common case. Copying here also guarantees a bit-exact bypass
        // (important for bit-perfect playback and for the "balance centered" default).
        if (targetLeft == 1.0f &&
            targetRight == 1.0f &&
            currentLeftGain == 1.0f &&
            currentRightGain == 1.0f
        ) {
            copyThrough(inputBuffer, remaining)
            return
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        val frameCount = remaining / bytesPerFrame
        val targetMono = (targetLeft + targetRight) * 0.5f
        val coefficient = rampCoefficient

        var left = currentLeftGain
        var right = currentRightGain
        var mono = currentMonoGain

        repeat(frameCount) {
            if (channelCount == 1) {
                mono = nextGain(mono, targetMono, coefficient)
                val sample = ByteUtils.readSample(inputBuffer, encoding)
                ByteUtils.writeSample(outputBuffer, sample * mono, encoding)
            } else {
                left = nextGain(left, targetLeft, coefficient)
                right = nextGain(right, targetRight, coefficient)

                ByteUtils.writeSample(
                    outputBuffer,
                    ByteUtils.readSample(inputBuffer, encoding) * left,
                    encoding
                )
                ByteUtils.writeSample(
                    outputBuffer,
                    ByteUtils.readSample(inputBuffer, encoding) * right,
                    encoding
                )

                // Front left/right are the first two channels. Pass the rest through.
                repeat(channelCount - 2) {
                    ByteUtils.writeSample(
                        outputBuffer,
                        ByteUtils.readSample(inputBuffer, encoding),
                        encoding
                    )
                }
            }
        }

        currentLeftGain = left
        currentRightGain = right
        currentMonoGain = mono

        // Copy a trailing partial frame, if any. This keeps the byte count unchanged.
        if (inputBuffer.hasRemaining()) {
            outputBuffer.put(inputBuffer)
        }
        outputBuffer.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // Start each stream at the requested balance; no fade-in from the previous stream.
        rampCoefficient = if (inputAudioFormat.sampleRate > 0) {
            1.0f - exp(-1.0f / (BALANCE_RAMP_SECONDS * inputAudioFormat.sampleRate))
        } else {
            1.0f
        }
        snapCurrentGainsToTargets()
    }

    override fun onReset() {
        currentLeftGain = 1.0f
        currentRightGain = 1.0f
        currentMonoGain = 1.0f
        rampCoefficient = 1.0f
    }

    private fun snapCurrentGainsToTargets() {
        currentLeftGain = targetLeftGain
        currentRightGain = targetRightGain
        currentMonoGain = (targetLeftGain + targetRightGain) * 0.5f
    }

    private fun copyThrough(inputBuffer: ByteBuffer, remaining: Int) {
        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    private fun nextGain(current: Float, target: Float, coefficient: Float): Float {
        if (current == target) return target
        val next = current + (target - current) * coefficient
        return if (abs(target - next) <= GAIN_EPSILON) target else next
    }

    private fun sanitizeGain(gain: Float): Float {
        return if (gain.isFinite()) gain.coerceIn(0.0f, 1.0f) else 1.0f
    }

    private companion object {
        const val BALANCE_RAMP_SECONDS = 0.010f
        const val GAIN_EPSILON = 1.0e-4f
    }
}
