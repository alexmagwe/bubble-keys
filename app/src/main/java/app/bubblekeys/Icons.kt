package app.bubblekeys

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Key icons as strokes in a box from -u to u, so they never depend on a font having the glyph. */
object Icons {
    enum class Glyph { SHIFT, SHIFT_ONE, CAPS_LOCK, DELETE, ENTER, SEARCH, SEND, SMILEY, MIC, MIC_ON }

    private val p = Path()

    fun draw(c: Canvas, g: Glyph, u: Float, paint: Paint) {
        p.rewind()
        val fill = g == Glyph.SHIFT_ONE || g == Glyph.CAPS_LOCK
        when (g) {
            Glyph.SHIFT, Glyph.SHIFT_ONE, Glyph.CAPS_LOCK -> {
                val top = if (g == Glyph.CAPS_LOCK) -0.95f else -0.8f
                p.moveTo(0f, top * u)
                p.lineTo(0.78f * u, (top + 0.78f) * u); p.lineTo(0.36f * u, (top + 0.78f) * u)
                p.lineTo(0.36f * u, (top + 1.42f) * u); p.lineTo(-0.36f * u, (top + 1.42f) * u)
                p.lineTo(-0.36f * u, (top + 0.78f) * u); p.lineTo(-0.78f * u, (top + 0.78f) * u); p.close()
                if (g == Glyph.CAPS_LOCK) { p.moveTo(-0.36f * u, 0.82f * u); p.lineTo(0.36f * u, 0.82f * u) }
            }
            Glyph.DELETE -> {
                p.moveTo(-0.95f * u, 0f); p.lineTo(-0.45f * u, -0.62f * u); p.lineTo(0.95f * u, -0.62f * u)
                p.lineTo(0.95f * u, 0.62f * u); p.lineTo(-0.45f * u, 0.62f * u); p.close()
                p.moveTo(-0.05f * u, -0.25f * u); p.lineTo(0.45f * u, 0.25f * u)
                p.moveTo(0.45f * u, -0.25f * u); p.lineTo(-0.05f * u, 0.25f * u)
            }
            Glyph.ENTER -> {
                p.moveTo(0.8f * u, -0.7f * u); p.lineTo(0.8f * u, 0.15f * u); p.lineTo(-0.75f * u, 0.15f * u)
                p.moveTo(-0.35f * u, -0.25f * u); p.lineTo(-0.78f * u, 0.15f * u); p.lineTo(-0.35f * u, 0.55f * u)
            }
            Glyph.SEARCH -> {
                p.addCircle(-0.15f * u, -0.15f * u, 0.55f * u, Path.Direction.CW)
                p.moveTo(0.25f * u, 0.25f * u); p.lineTo(0.8f * u, 0.8f * u)
            }
            Glyph.SEND -> {
                p.moveTo(-0.8f * u, 0f); p.lineTo(0.75f * u, 0f)
                p.moveTo(0.2f * u, -0.55f * u); p.lineTo(0.78f * u, 0f); p.lineTo(0.2f * u, 0.55f * u)
            }
            Glyph.MIC, Glyph.MIC_ON -> {
                // listening: the head is filled in, the stand stays a line
                if (g == Glyph.MIC_ON) {
                    p.addRoundRect(-0.3f * u, -0.85f * u, 0.3f * u, 0.22f * u, 0.3f * u, 0.3f * u, Path.Direction.CW)
                    val old = paint.style; paint.style = Paint.Style.FILL_AND_STROKE; c.drawPath(p, paint); paint.style = old
                    p.rewind()
                } else p.addRoundRect(-0.3f * u, -0.85f * u, 0.3f * u, 0.22f * u, 0.3f * u, 0.3f * u, Path.Direction.CW)
                p.addArc(-0.56f * u, -0.45f * u, 0.56f * u, 0.47f * u, 0f, 180f)
                p.moveTo(0f, 0.47f * u); p.lineTo(0f, 0.82f * u)
                p.moveTo(-0.3f * u, 0.82f * u); p.lineTo(0.3f * u, 0.82f * u)
            }
            Glyph.SMILEY -> {
                p.addCircle(0f, 0f, 0.82f * u, Path.Direction.CW)
                p.addCircle(-0.3f * u, -0.22f * u, 0.06f * u, Path.Direction.CW)
                p.addCircle(0.3f * u, -0.22f * u, 0.06f * u, Path.Direction.CW)
                p.addArc(-0.45f * u, -0.25f * u, 0.45f * u, 0.45f * u, 25f, 130f)
            }
        }
        val old = paint.style
        if (fill) paint.style = Paint.Style.FILL_AND_STROKE
        c.drawPath(p, paint)
        paint.style = old
    }
}
