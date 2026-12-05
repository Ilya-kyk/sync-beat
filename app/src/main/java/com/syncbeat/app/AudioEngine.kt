package com.syncbeat.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Frame-scheduled click engine.
 *
 * AudioTrack runs continuously. Clicks are inserted into PCM blocks at frame positions
 * derived from AudioTimestamp (MONOTONIC timebase), rather than using Handler delays.
 * This substantially reduces scheduler jitter compared with timer-based playback.
 */
class AudioEngine {
    private val sampleRate = 48_000
    private val running = AtomicBoolean(false)
    @Volatile private var targetStartNs: Long = 0L
    @Volatile private var bpm: Int = 120
    @Volatile private var meterNumerator: Int = 4
    @Volatile private var accentFirst: Boolean = true
    @Volatile private var volume: Float = 0.75f
    @Volatile private var sound: String = "classic"
    @Volatile var isPlaying: Boolean = false
        private set
    @Volatile var lastOutputTimestampNs: Long = 0L
        private set
    private var track: AudioTrack? = null
    private var writer: Thread? = null

    fun update(bpm: Int, meter: Int, volumePercent: Int, sound: String) {
        this.bpm = bpm.coerceIn(40, 300)
        this.meterNumerator = meter.coerceIn(1, 12)
        this.volume = (volumePercent.coerceIn(0, 100) / 100f)
        this.sound = sound
    }

    @Synchronized
    fun startAt(localMonotonicNs: Long): Boolean {
        if (running.get()) stopLocked()
        targetStartNs = localMonotonicNs
        beatNumber = 0
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)
        val bufferBytes = (minBuffer * 2).coerceAtLeast(4096)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder().setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val audioTrack = try {
            try {
                AudioTrack.Builder()
                    .setAudioAttributes(attributes).setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (_: Throwable) {
                AudioTrack.Builder()
                    .setAudioAttributes(attributes).setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }
        } catch (_: Throwable) {
            isPlaying = false
            return false
        }
        if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
            audioTrack.release()
            isPlaying = false
            return false
        }
        track = audioTrack
        running.set(true)
        isPlaying = true
        writer = Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) } catch (_: Throwable) {}
            renderLoop(audioTrack)
        }, "SyncBeat-Audio").apply { start() }
        return true
    }

    private fun renderLoop(at: AudioTrack) {
        val blockFrames = 240 // 5 ms at 48 kHz
        val pcm = ShortArray(blockFrames)
        var writtenFrames = 0L
        var nextBeatFrame = Long.MIN_VALUE
        val timestamp = AudioTimestamp()
        try {
            at.play()
            while (running.get()) {
                val hasTimestamp = at.getTimestamp(timestamp)
                if (hasTimestamp) {
                    lastOutputTimestampNs = timestamp.nanoTime
                    if (nextBeatFrame == Long.MIN_VALUE) {
                        val deltaNs = targetStartNs - timestamp.nanoTime
                        nextBeatFrame = timestamp.framePosition +
                            (deltaNs.coerceAtLeast(0L) * sampleRate / 1_000_000_000L)
                    }
                }
                java.util.Arrays.fill(pcm, 0)
                if (hasTimestamp && nextBeatFrame != Long.MIN_VALUE) {
                    val framesPerBeat = sampleRate.toDouble() * 60.0 / bpm.coerceIn(40, 300)
                    // Skip an event only if it is already behind the frames submitted to AudioTrack.
                    while (nextBeatFrame < writtenFrames) nextBeatFrame += framesPerBeat.toLong().coerceAtLeast(1L)
                    var eventFrame = nextBeatFrame
                    while (eventFrame < writtenFrames + blockFrames) {
                        val offset = (eventFrame - writtenFrames).toInt()
                        renderClick(pcm, offset, if (meterNumerator > 0 && accentFirst && beatNumber == 0) 1f else 0.72f)
                        beatNumber = (beatNumber + 1) % meterNumerator
                        nextBeatFrame = (eventFrame + framesPerBeat).toLong()
                        eventFrame = nextBeatFrame
                    }
                }
                val written = at.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                if (written > 0) writtenFrames += written
                if (written < 0) break
            }
        } catch (_: Throwable) {
        } finally {
            try { at.pause(); at.flush(); at.stop() } catch (_: Throwable) {}
            at.release()
            if (track === at) track = null
            running.set(false)
            isPlaying = false
        }
    }

    @Volatile private var beatNumber = 0
    private fun renderClick(buffer: ShortArray, offset: Int, accent: Float) {
        val amplitude = (volume * accent * 26000f).toInt().coerceIn(0, 30000)
        val hz = when (sound) {
            "wood" -> if (accent > .9f) 1450.0 else 930.0
            "soft" -> if (accent > .9f) 700.0 else 520.0
            "digital" -> if (accent > .9f) 1900.0 else 1400.0
            else -> if (accent > .9f) 1250.0 else 820.0
        }
        val length = (sampleRate * 0.035).toInt()
        for (i in 0 until minOf(length, buffer.size - offset)) {
            val envelope = 1.0 - i.toDouble() / length
            val sample = sin(2.0 * PI * hz * i / sampleRate) * envelope * amplitude
            buffer[offset + i] = sample.toInt().toShort()
        }
    }

    @Synchronized
    private fun stopLocked() {
        if (!running.get()) { isPlaying = false; return }
        running.set(false)
        try { track?.pause() } catch (_: Throwable) {}
        try { writer?.join(800L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        writer = null
        isPlaying = false
    }

    @Synchronized
    fun stop() = stopLocked()

    fun release() = stop()
}
