package app.bubblekeys

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.atan2
import kotlin.math.min

/**
 * Draws a [Droplet] as a drop of clear water lit from above-left.
 *
 * Every gradient is built once in unit space (a circle of radius 1) and never mutated. To place
 * one as an ellipse, the canvas is transformed and the outline is drawn through the inverse
 * transform, so the fill always follows the deformed rim exactly and nothing allocates per frame.
 * Layers, back to front: contact shadow, caustic on the ground, body (clear centre, dark
 * saturated edge), dome sheen, caustic crescent inside the lower edge, sky reflection, the hot
 * specular point, the rim skin, then the label squashed with the body.
 */
class DropletPainter(private val dp: Float) {
    private fun argb(a: Float, r: Int, g: Int, b: Int) = Color.argb((a * 255).toInt().coerceIn(0, 255), r, g, b)

    private fun unitRadial(vararg stops: Pair<Float, Int>) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
    }

    private val shadow = unitRadial(0f to argb(0.55f, 0, 4, 12), 0.6f to argb(0.25f, 0, 4, 12), 1f to argb(0f, 0, 4, 12))
    private val groundCaustic = unitRadial(0f to argb(1f, 120, 220, 255), 1f to argb(0f, 120, 220, 255))
    private val body = unitRadial(
        0f to argb(0.16f, 60, 140, 230), 0.5f to argb(0.26f, 28, 90, 185),
        0.80f to argb(0.72f, 6, 30, 78), 1f to argb(0.86f, 4, 20, 56),
    )
    private val crescent = unitRadial(0f to argb(1f, 190, 245, 255), 0.5f to argb(0.4f, 110, 210, 255), 1f to argb(0f, 110, 210, 255))
    private val sky = unitRadial(0f to argb(0.36f, 255, 255, 255), 0.6f to argb(0.10f, 255, 255, 255), 1f to argb(0f, 255, 255, 255))
    private val specular = unitRadial(0f to Color.WHITE, 0.45f to argb(0.9f, 255, 255, 255), 1f to argb(0f, 255, 255, 255))
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 0f, 1f,
            intArrayOf(argb(0.30f, 220, 240, 255), argb(0.06f, 220, 240, 255), argb(0f, 220, 240, 255)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * dp }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private val path = Path()
    private val tmp = Path()
    private val m = Matrix()
    private val inv = Matrix()

    /** Fill [outline] with a unit-space [paint] mapped onto the ellipse (cx, cy, rx, ry), rotated by [deg]. */
    private fun fillEllipse(c: Canvas, outline: Path, cx: Float, cy: Float, rx: Float, ry: Float, paint: Paint, deg: Float = 0f) {
        m.setTranslate(cx, cy); m.preRotate(deg); m.preScale(rx, ry)
        if (!m.invert(inv)) return
        outline.transform(inv, tmp)
        c.save(); c.concat(m); c.drawPath(tmp, paint); c.restore()
    }

    private fun groundEllipse(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, paint: Paint) {
        c.save(); c.translate(cx, cy); c.scale(rx, ry); c.drawCircle(0f, 0f, 1f, paint); c.restore()
    }

    /** Rim gradient depends only on the key's place relative to the light, so it is built once per key. */
    fun rimShaderFor(k: Droplet): Shader {
        val lx = k.lightX; val ly = k.lightY
        return LinearGradient(
            k.cx + lx * k.w / 2, k.cy + ly * k.h / 2, k.cx - lx * k.w / 2, k.cy - ly * k.h / 2,
            intArrayOf(argb(0.95f, 235, 250, 255), argb(0.30f, 150, 215, 255), argb(0.60f, 150, 215, 255)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    fun draw(c: Canvas, k: Droplet, rimShader: Shader, label: KeyLabel, labelSize: Float) {
        val lx = k.lightX; val ly = k.lightY
        val sq = k.s.coerceAtLeast(0f)
        val w = k.w * k.scaleX; val h = k.h * k.scaleY
        val cy = k.cy + (k.h - h) / 2f
        val lightDeg = Math.toDegrees(atan2(ly, lx).toDouble()).toFloat() + 90f
        k.outline(path)

        // on the ground
        groundEllipse(c, k.cx - lx * 4f * dp, cy + h * 0.42f, w * 0.62f, h * 0.5f, shadow)
        groundCaustic.alpha = ((0.28f + 0.35f * sq) * 255).toInt().coerceIn(0, 255)
        groundEllipse(c, k.cx - lx * w * 0.18f, cy + h * 0.46f, w * 0.34f, h * 0.16f, groundCaustic)

        // the water itself
        fillEllipse(c, path, k.cx, cy + h * 0.04f, w * 0.60f, h * 0.62f, body)
        m.setTranslate(0f, cy - h / 2f); m.preScale(1f, h * 0.6f); m.invert(inv)
        path.transform(inv, tmp); c.save(); c.concat(m); c.drawPath(tmp, sheen); c.restore()
        crescent.alpha = ((0.70f + 0.30f * sq) * 255).toInt().coerceIn(0, 255)
        fillEllipse(c, path, k.cx - lx * w * 0.10f, cy + h * 0.33f, w * 0.40f, h * 0.20f, crescent)
        fillEllipse(c, path, k.cx + lx * w * 0.20f, cy + ly * h * 0.24f - 2f * dp * sq, w * 0.34f, h * 0.16f, sky, lightDeg)
        fillEllipse(c, path, k.cx + lx * w * 0.26f, cy + ly * h * 0.33f - 1.5f * dp * sq,
            min(w, 46f * dp) * 0.13f, h * 0.075f, specular, lightDeg)
        rim.shader = rimShader
        c.drawPath(path, rim)

        // the label, squashed with the body
        c.save()
        c.translate(k.cx, k.cy + k.h / 2f); c.scale(k.scaleX, k.scaleY); c.translate(0f, -k.h / 2f)
        drawLabel(c, label, labelSize)
        c.restore()
    }

    private fun drawLabel(c: Canvas, label: KeyLabel, size: Float) {
        when (label) {
            is KeyLabel.Text -> {
                text.textSize = size
                text.isFakeBoldText = label.text.length > 1
                val base = -(text.ascent() + text.descent()) / 2f
                text.color = argb(0.55f, 0, 25, 60); c.drawText(label.text, 0f, base + 1.5f * dp, text)
                text.color = argb(0.96f, 240, 250, 255); c.drawText(label.text, 0f, base, text)
            }
            is KeyLabel.Icon -> {
                val u = size * 0.5f
                icon.strokeWidth = 1.9f * dp
                icon.color = argb(0.55f, 0, 25, 60); c.save(); c.translate(0f, 1.5f * dp); Icons.draw(c, label.icon, u, icon); c.restore()
                icon.color = argb(0.96f, 240, 250, 255); Icons.draw(c, label.icon, u, icon)
            }
        }
    }
}

sealed interface KeyLabel {
    data class Text(val text: String) : KeyLabel
    data class Icon(val icon: Icons.Glyph) : KeyLabel
}
