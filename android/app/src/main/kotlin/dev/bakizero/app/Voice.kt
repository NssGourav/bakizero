package dev.bakizero.app

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Records 16 kHz mono WAV, the format Saaras works best with. It only runs between start and stop. */
class Recorder {
    @Volatile private var running = false

    /** Returns the recording, or null if nothing louder than room noise was heard. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun record(): ByteArray? = withContext(Dispatchers.IO) {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, RATE))
        check(mic.state == AudioRecord.STATE_INITIALIZED) { "The microphone is not available" }
        val sound = ByteArrayOutputStream()
        var loudest = 0
        try {
            running = true
            mic.startRecording()
            val buffer = ShortArray(RATE / 10)
            while (running && sound.size() < MAX_SECONDS * RATE * 2) {
                val read = mic.read(buffer, 0, buffer.size)
                if (read <= 0) break
                val bytes = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until read) { bytes.putShort(buffer[i]); loudest = maxOf(loudest, abs(buffer[i].toInt())) }
                sound.write(bytes.array())
            }
            mic.stop()
        } finally {
            running = false
            mic.release()
        }
        if (loudest < QUIET) null else wav(sound.toByteArray())
    }

    fun stop() { running = false }

    private fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(pcm.size); put(pcm)
    }.array()

    companion object {
        private const val RATE = 16_000
        private const val QUIET = 500
        const val MAX_SECONDS = 28
    }
}

/** Plays one reply at a time from memory. */
class Speaker {
    private var player: MediaPlayer? = null

    /** Plays to the end, so that a question is never recorded as its own answer. */
    suspend fun playToEnd(mp3: ByteArray) = suspendCancellableCoroutine { waiting ->
        play(mp3) { if (waiting.isActive) waiting.resume(Unit) }
        waiting.invokeOnCancellation { stop() }
    }

    fun play(mp3: ByteArray, onEnd: () -> Unit = {}) {
        stop()
        player = MediaPlayer().apply {
            setDataSource(object : MediaDataSource() {
                override fun getSize() = mp3.size.toLong()
                override fun close() = Unit
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= mp3.size) return -1
                    val count = minOf(size, mp3.size - position.toInt())
                    mp3.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
                    return count
                }
            })
            setOnPreparedListener { it.start() }
            setOnCompletionListener { onEnd() }
            setOnErrorListener { _, _, _ -> onEnd(); true }
            prepareAsync()
        }
    }

    fun stop() { player?.release(); player = null }
}
