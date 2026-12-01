package app.bubblekeys

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import android.util.Log
import java.io.File
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

/**
 * What the keyboard's glass shows behind the drops: the owner's own photo, or the default night of
 * soft lights. Either way condensation beads sit on top, so it reads as wet glass. The one place
 * that answers "what is the background"; the keyboard asks [stamp] to know when to rebuild.
 */
object Backgrounds {
    private fun file(c: Context) = File(c.filesDir, "background.jpg")

    /** Changes whenever the background does; 0 for the default. */
    fun stamp(c: Context): Long = file(c).let { if (it.exists()) it.lastModified() else 0L }

    fun hasCustom(c: Context) = file(c).exists()

    fun clear(c: Context) { file(c).delete() }

    /** Copy the picked image into the app, scaled down to what a keyboard needs. */
    fun save(c: Context, uri: Uri): Boolean = try {
        val src = ImageDecoder.createSource(c.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_SIDE) {
                val k = MAX_SIDE.toFloat() / longest
                dec.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
            }
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val tmp = File(c.filesDir, "background.tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        tmp.renameTo(file(c))
    } catch (e: Exception) {
        Log.e("BubbleKeys", "could not use that image", e)
        false
    }

    fun build(c: Context, w: Int, h: Int, dp: Float): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val photo = file(c).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        if (photo != null) {
            drawCover(canvas, photo, w, h)
            photo.recycle()
            // dim it so white labels always read
            canvas.drawColor(Color.argb(96, 2, 8, 18))
        } else {
            drawNight(canvas, w, h, dp)
        }
        drawBeads(canvas, w, h, dp)
        val edge = Paint().apply { color = Color.argb(60, 160, 215, 255) }
        canvas.drawRect(0f, 0f, w.toFloat(), dp * 0.75f, edge)
        return bmp
    }

    /** Fill the area, cropping the photo's overflow from its centre. */
    private fun drawCover(c: Canvas, photo: Bitmap, w: Int, h: Int) {
        val k = max(w.toFloat() / photo.width, h.toFloat() / photo.height)
        val sw = (w / k).toInt(); val sh = (h / k).toInt()
        val sx = (photo.width - sw) / 2; val sy = (photo.height - sh) / 2
        c.drawBitmap(photo, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun withA(col: Int, alpha: Float) =
        Color.argb((alpha * 255).toInt().coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))

    /** Out-of-focus lights and wet-glass streaks: something for the drops to bend. */
    private fun drawNight(c: Canvas, w: Int, h: Int, dp: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Color.rgb(13, 32, 54), Color.rgb(8, 22, 38), Color.rgb(4, 11, 21)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        val rnd = Random(7)
        val hues = intArrayOf(Color.rgb(90, 170, 255), Color.rgb(60, 220, 230), Color.rgb(150, 120, 255), Color.WHITE, Color.rgb(70, 140, 255))
        repeat(26) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
            val r = (18 + rnd.nextFloat() * 70) * dp; val col = hues[rnd.nextInt(hues.size)]; val al = 0.10f + rnd.nextFloat() * 0.20f
            p.shader = RadialGradient(x, y, r, intArrayOf(withA(col, al), withA(col, al * 0.6f), withA(col, 0f)), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
        }
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        val streak = Color.rgb(160, 210, 255)
        repeat(40) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val len = (20 + rnd.nextFloat() * 90) * dp
            p.shader = LinearGradient(x, y, x + len * 0.3f, y + len,
                intArrayOf(withA(streak, 0f), withA(streak, 0.05f + rnd.nextFloat() * 0.07f), withA(streak, 0f)), null, Shader.TileMode.CLAMP)
            p.strokeWidth = (0.6f + rnd.nextFloat()) * dp
            c.drawLine(x, y, x + len * 0.3f, y + len, p)
        }
    }

    /** Tiny still droplets of condensation on the glass. */
    private fun drawBeads(c: Canvas, w: Int, h: Int, dp: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = Random(11)
        repeat(220) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
            val s = (0.5f + rnd.nextFloat().pow(3) * 2.4f) * dp
            p.color = Color.argb(102, 0, 5, 14); c.drawOval(x - s, y - s * 0.9f + s * 0.4f, x + s, y + s * 0.9f + s * 0.4f, p)
            p.color = Color.argb(26, 170, 220, 255); c.drawOval(x - s, y - s * 0.9f, x + s, y + s * 0.9f, p)
            p.color = Color.argb(140, 255, 255, 255); c.drawCircle(x - s * 0.35f, y - s * 0.35f, s * 0.22f, p)
        }
    }

    private const val MAX_SIDE = 1600
}
