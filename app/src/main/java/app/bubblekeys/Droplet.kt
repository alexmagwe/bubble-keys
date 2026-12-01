package app.bubblekeys

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * One water-drop key: where it sits, and the two springs that make it feel liquid.
 *
 * [s] is the body squash: 1 = pressed flat and wide, 0 = at rest, below 0 = stretched tall
 * (the overshoot after release). [d] is the rim: each of the [RIM_N] points around the edge can
 * move in or out, and each is tied to its neighbours (surface tension), so a dent made by the
 * finger travels round the drop as a wobble.
 */
class Droplet(val def: KeyDef) {
    var cx = 0f; var cy = 0f; var w = 0f; var h = 0f

    var s = 0f; private var sv = 0f
    var down = false; private set
    private val d = FloatArray(RIM_N)
    private val v = FloatArray(RIM_N)
    private val dent = FloatArray(RIM_N)
    private var lean = 0f
    var resting = true; private set

    /** Direction to the light, from this key's centre (unit vector). Set once at layout. */
    var lightX = 0f; var lightY = -1f

    /** How far the top leans toward where the finger landed, in pixels at full squash. */
    var leanPx = 2f

    val scaleX get() = 1f + SQUASH_X * s
    val scaleY get() = 1f - SQUASH_Y * s

    fun press(tx: Float, ty: Float) {
        down = true; resting = false
        val a = atan2((ty - cy) / h, (tx - cx) / w)
        for (i in 0 until RIM_N) {
            var da = abs(((i.toFloat() / RIM_N) * TWO_PI - a + PI.toFloat() * 3f) % TWO_PI - PI.toFloat())
            da /= 0.55f
            dent[i] = exp(-da * da)
            v[i] -= 2.6f * dent[i]
        }
        lean = ((tx - cx) / (w / 2f)).coerceIn(-1f, 1f)
        sv += 7f
    }

    /** Let go: the dent pops back out and the body overshoots upward. */
    fun release() {
        if (!down) return
        down = false; resting = false
        for (i in 0 until RIM_N) v[i] += 3.2f * dent[i]
    }

    /** The water around a pressed key stirs a little. */
    fun stir(amount: Float) { sv += amount; resting = false }

    /** Advance by [dt] seconds. Returns true while still moving. */
    fun step(dt: Float): Boolean {
        if (resting && !down) return false
        val h = dt / SUBSTEPS
        var moving = false
        repeat(SUBSTEPS) {
            val k: Float; val c: Float; val target: Float
            if (down) { k = 760f; c = 30f; target = 1f } else { k = 330f; c = 6.8f; target = 0f }
            sv += (-k * (s - target) - c * sv) * h
            s += sv * h
            for (i in 0 until RIM_N) {
                val l = d[(i + RIM_N - 1) % RIM_N]; val r = d[(i + 1) % RIM_N]
                var f = -520f * d[i] + 2600f * (l + r - 2f * d[i]) - 9f * v[i]
                if (down) f -= 95f * dent[i]          // the finger holds a soft dent
                v[i] += f * h
            }
            for (i in 0 until RIM_N) d[i] += v[i] * h
        }
        if (abs(s - (if (down) 1f else 0f)) > 0.002f || abs(sv) > 0.02f) moving = true
        if (!moving) for (i in 0 until RIM_N) if (abs(d[i]) > 0.001f || abs(v[i]) > 0.01f) { moving = true; break }
        if (!moving && !down) {
            s = 0f; sv = 0f; d.fill(0f); v.fill(0f); lean = 0f; resting = true
        }
        return moving || down
    }

    /** The lean term the shader adds to x: how far the top shifts toward the finger, in px, right now. */
    val leanNow get() = lean * s * leanPx

    /**
     * The rim as Fourier terms for the water shader: out[o] = mean, then cos/sin pairs for
     * harmonics 1..[HARM]. Twelve numbers describe the wobble well enough at key size.
     */
    fun harmonics(out: FloatArray, o: Int) {
        if (resting) { java.util.Arrays.fill(out, o, o + 1 + HARM * 2, 0f); return }
        var mean = 0f
        for (i in 0 until RIM_N) mean += d[i]
        out[o] = mean / RIM_N
        for (m in 1..HARM) {
            var c = 0f; var s = 0f
            for (i in 0 until RIM_N) { c += d[i] * COS[m][i]; s += d[i] * SIN[m][i] }
            out[o + m * 2 - 1] = c * 2f / RIM_N; out[o + m * 2] = s * 2f / RIM_N
        }
    }

    /** The deformed outline, as a smooth closed curve through the rim points. */
    fun outline(out: Path, grow: Float = 0f) {
        val a = w / 2f + grow; val b = h / 2f + grow
        val sx = scaleX; val sy = scaleY
        val pivotY = h / 2f                    // squash from the base the drop sits on
        val minAB = min(a, b)
        for (i in 0 until RIM_N) {
            var x = a * UX[i]; var y = b * UY[i]
            val len = hypot(x, y).coerceAtLeast(1e-3f)
            val m = minAB * d[i]
            x += x / len * m; y += y / len * m
            x = x * sx + lean * s * leanPx * ((pivotY - y) / h)
            y = pivotY + (y - pivotY) * sy
            px[i] = cx + x; py[i] = cy + y
        }
        out.rewind()
        val last = RIM_N - 1
        out.moveTo((px[last] + px[0]) / 2f, (py[last] + py[0]) / 2f)
        for (i in 0 until RIM_N) {
            val j = (i + 1) % RIM_N
            out.quadTo(px[i], py[i], (px[i] + px[j]) / 2f, (py[i] + py[j]) / 2f)
        }
        out.close()
    }

    companion object {
        const val RIM_N = 48
        const val HARM = 6
        private val COS = Array(HARM + 1) { m -> FloatArray(RIM_N) { i -> cos(m * i * PI.toFloat() * 2f / RIM_N) } }
        private val SIN = Array(HARM + 1) { m -> FloatArray(RIM_N) { i -> sin(m * i * PI.toFloat() * 2f / RIM_N) } }
        const val SQUASH_X = 0.15f
        const val SQUASH_Y = 0.24f
        private const val SUBSTEPS = 6
        private const val SQ_EXP = 3.1f
        private const val TWO_PI = (PI * 2).toFloat()

        /** Rest outline for a unit drop: a squircle, rounder than a rounded rectangle. */
        private val UX = FloatArray(RIM_N)
        private val UY = FloatArray(RIM_N)
        private val px = FloatArray(RIM_N)
        private val py = FloatArray(RIM_N)

        init {
            for (i in 0 until RIM_N) {
                val t = i.toFloat() / RIM_N * TWO_PI
                val c = cos(t); val s = sin(t)
                UX[i] = sign(c) * abs(c).pow(2f / SQ_EXP)
                UY[i] = sign(s) * abs(s).pow(2f / SQ_EXP)
            }
        }
    }
}
