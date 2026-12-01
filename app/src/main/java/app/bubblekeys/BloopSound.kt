package app.bubblekeys

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.random.Random

/**
 * The sound of a bubble: a short sine whose pitch rises fast (a bubble's note climbs as it
 * shrinks at the surface). Synthesised once into small WAV files, then played through SoundPool,
 * which is built for low-latency overlapping clicks.
 */
class BloopSound(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val small: List<Int>
    private val big: Int

    init {
        val dir = File(context.cacheDir, "bloops").apply { mkdirs() }
        small = listOf(360f, 395f, 430f).mapIndexed { i, f -> pool.load(write(File(dir, "s$i.wav"), f, 0.11f).path, 1) }
        big = pool.load(write(File(dir, "big.wav"), 250f, 0.14f).path, 1)
    }

    fun play(heavy: Boolean) {
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val id = if (heavy) big else small[Random.nextInt(small.size)]
        pool.play(id, VOLUME, VOLUME, 1, 0, 0.96f + Random.nextFloat() * 0.08f)
    }

    fun release() = pool.release()

    private fun write(file: File, f0: Float, seconds: Float): File {
        if (file.exists()) return file
        val rate = 44100
        val n = (rate * seconds).toInt()
        val pcm = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        var phase = 0.0
        val rise = ln(2.6) / 0.07          // pitch climbs to 2.6x in 70 ms
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val f = f0 * exp(rise * t.coerceAtMost(0.07))
            phase += 2 * PI * f / rate
            val attack = (t / 0.006).coerceAtMost(1.0)
            val env = attack * exp(-t / (seconds * 0.28))
            pcm.putShort((sin(phase) * env * 0.9 * Short.MAX_VALUE).toInt().toShort())
        }
        FileOutputStream(file).use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + n * 2); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
                putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(n * 2)
            }
            out.write(header.array()); out.write(pcm.array())
        }
        return file
    }

    private companion object { const val VOLUME = 0.32f }
}
