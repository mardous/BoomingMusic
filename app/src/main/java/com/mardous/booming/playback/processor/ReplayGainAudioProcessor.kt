package com.mardous.booming.playback.processor

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.mardous.booming.data.local.ReplayGainTagExtractor
import com.mardous.booming.data.model.replaygain.ReplayGain
import com.mardous.booming.data.model.replaygain.ReplayGainMode
import com.mardous.booming.playback.contentUri
import java.nio.ByteBuffer
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

@OptIn(UnstableApi::class)
class ReplayGainAudioProcessor(
    var mode: ReplayGainMode = ReplayGainMode.Off,
    var preAmpGain: Float = 0f,
    var preAmpGainWithoutTag: Float = 0f
) : BaseAudioProcessor() {

    private val period = Timeline.Period()
    private val window = Timeline.Window()

    private var currentUri: Uri? = null

    @Volatile
    private var currentGain: ReplayGain? = null

    private val gain: Float
        get() = currentGain?.let { rg ->
            var adjustDB: Float
            var peak: Float

            when (mode) {
                ReplayGainMode.Album -> {
                    adjustDB = if (rg.albumGain != 0f) rg.albumGain else rg.trackGain
                    peak = if (rg.albumPeak != 1f) rg.albumPeak else rg.trackPeak
                }

                ReplayGainMode.Track -> {
                    adjustDB = if (rg.trackGain != 0f) rg.trackGain else rg.albumGain
                    peak = if (rg.trackPeak != 1f) rg.trackPeak else rg.albumPeak
                }

                ReplayGainMode.Off -> return 0f
            }

            if (adjustDB == 0f) {
                adjustDB = preAmpGainWithoutTag
            } else {
                adjustDB += preAmpGain

                if (peak in 0f..1f) {
                    val peakDB = -20f * log10(peak.toDouble()).toFloat()
                    adjustDB = min(adjustDB, peakDB)
                }
            }

            adjustDB
        } ?: 0f

    /** Ignored once the pipeline moved past [uri], so a late read cannot scale the wrong track. */
    @Synchronized
    fun submitGain(uri: Uri, replayGain: ReplayGain) {
        val expectedUri = currentUri
        if (expectedUri == null || expectedUri == uri) {
            currentGain = replayGain
        }
    }

    /** Runs before the new item's first buffer, so the gain applies from its very first sample. */
    @Synchronized
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val uri = streamMetadata.resolveMediaUri()
        currentUri = uri
        // Peek only; a tag read would block the audio thread.
        if (uri != null) currentGain = ReplayGainTagExtractor.peek(uri)
    }

    private fun AudioProcessor.StreamMetadata.resolveMediaUri(): Uri? {
        val periodUid = periodUid ?: return null
        if (timeline.isEmpty) return null
        val windowIndex = timeline.getPeriodByUid(periodUid, period).windowIndex
        return timeline.getWindow(windowIndex, window).mediaItem.contentUri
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

        val gainDB = gain
        if (gainDB == 0f) {
            copyThrough(inputBuffer, remaining)
            return
        }

        val delta = 10.0.pow(gainDB / 20.0).toFloat()
        if (!delta.isFinite()) {
            copyThrough(inputBuffer, remaining)
            return
        }

        val bytesPerSample = bytesPerFrame / channelCount
        if (bytesPerSample <= 0) {
            copyThrough(inputBuffer, remaining)
            return
        }

        val sampleCount = remaining / bytesPerSample
        val outputBuffer = replaceOutputBuffer(remaining)

        repeat(sampleCount) {
            val sample = ByteUtils.readSample(inputBuffer, encoding) * delta
            ByteUtils.writeSample(outputBuffer, sample, encoding)
        }

        // Copy a trailing partial sample/frame, if any.
        if (inputBuffer.hasRemaining()) {
            outputBuffer.put(inputBuffer)
        }
        outputBuffer.flip()
    }

    private fun copyThrough(inputBuffer: ByteBuffer, remaining: Int) {
        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }
}
