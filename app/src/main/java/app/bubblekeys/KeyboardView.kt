package app.bubblekeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

enum class Shift { OFF, ONE, LOCK }

@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onKey(def: KeyDef)
        fun onPressFeedback(def: KeyDef)
        /** A function key held down; true when it did something, and then the tap is dropped. */
        fun onLongPress(def: KeyDef): Boolean
    }

    private val dp = resources.displayMetrics.density
    private val painter = DropletPainter(dp)

    /** Real refracting water on Android 13+; the painted look everywhere else, or if the shader fails. */
    private val water: WaterShader? = if (Build.VERSION.SDK_INT >= 33) WaterShader.create(dp) else null

    /**
     * The resting keyboard, shaded once and kept as a GPU texture (a hardware layer). This view then
     * only shades the small rectangles round keys that are moving, which is ~10x less work per frame.
     * The IME puts it behind this view. Null on the painted path.
     */
    val glass: View? = water?.let { WaterShader.create(dp) }?.let { still -> GlassView(context, still) }
    private val stillWater get() = (glass as GlassView?)?.water
    private var bgStamp = -1L

    private inner class GlassView(context: Context, val water: WaterShader) : View(context) {
        init { setLayerType(LAYER_TYPE_HARDWARE, null) }
        // exactly the keyboard's height, or a plain view would take the whole screen the IME offers
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), fullHeight)
        override fun onDraw(c: Canvas) {
            if (keys.isEmpty() || bg == null) return
            water.prepare(keys, atRest = true)
            water.fill(c, 0f, 0f, width.toFloat(), height.toFloat())
        }
    }

    /** Transparent band above the keys: room for the pop-up bubble and the upward overshoot. Not touchable. */
    val headroom = (76 * dp).toInt()
    /** Height kept free at the bottom for the system's navigation strip. */
    var navInset = 0; private set

    /** The strip the system gives the keyboard's own nav buttons (Android's navigation_bar_frame_height, 48dp by default). */
    private val imeButtonStrip = android.content.res.Resources.getSystem().let { r ->
        val id = r.getIdentifier("navigation_bar_frame_height", "dimen", "android")
        if (id != 0) r.getDimensionPixelSize(id) else (48 * dp).toInt()
    }

    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var enterLabel: KeyLabel = KeyLabel.Icon(Icons.Glyph.ENTER)

    private var rows: List<RowDef> = Layouts.rows(page)
    private var keys: List<Droplet> = emptyList()
    private var rimShaders: Map<Droplet, Shader> = emptyMap()
    private var labels: Map<Droplet, KeyLabel> = emptyMap()
    private var labelSizes: Map<Droplet, Float> = emptyMap()
    private var rowBands: List<Triple<Float, Float, List<Droplet>>> = emptyList()
    private var bg: Bitmap? = null

    private val bodyHeight get() = ((rows.sumOf { it.heightDp.toDouble() } + 4 + 10) * dp).toInt()

    init {
        isHapticFeedbackEnabled = true
        setOnApplyWindowInsetsListener { _, insets ->
            val bar = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            // With gesture navigation the inset is only the thin handle, but while a keyboard is up the
            // system draws its switch-keyboard and hide-keyboard buttons in a taller strip. Keep the keys above it.
            val bottom = maxOf(bar, imeButtonStrip)
            if (bottom != navInset) { navInset = bottom; requestLayout() }
            insets
        }
    }

    fun configure(page: Page, shift: Shift, enterLabel: KeyLabel) {
        val relayout = page != this.page
        this.page = page; this.shift = shift; this.enterLabel = enterLabel
        if (relayout) {
            rows = Layouts.rows(page)
            releaseAll(commit = false)
            if (width > 0) layoutKeys(width)
            requestLayout()
        }
        relabel()
        invalidate()
    }

    /** Labels change only with shift, page or the field's enter action, never per frame. */
    private fun relabel() {
        labels = keys.associateWith { labelFor(it.def) }
        labelSizes = keys.associateWith { labelSize(it) }
        if (width > 0 && height > 0) for (w in listOfNotNull(water, stillWater)) w.setLabels(width, height, keys, { labels.getValue(it) }, { labelSizes.getValue(it) })
        glass?.invalidate()
    }

    /** Rebuild the glass when the owner picks a new background. Cheap to call on every keyboard open. */
    fun refreshBackground() {
        if (Backgrounds.stamp(context) != bgStamp && width > 0) { buildBackground(); invalidate() }
    }

    private fun buildBackground() {
        val h = height - headroom
        if (width <= 0 || h <= 0) return
        bg?.recycle()
        bgStamp = Backgrounds.stamp(context)
        bg = Backgrounds.build(context, width, h, dp).also { b -> for (w in listOfNotNull(water, stillWater)) w.setBackground(b, headroom.toFloat()) }
        glass?.invalidate()
    }

    // ---------------------------------------------------------------- layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), fullHeight)
    }

    /** The whole keyboard window's height: headroom, keys, and the system's strip below. The emoji panel matches it. */
    val fullHeight get() = headroom + bodyHeight + navInset

    /** While dictating, the mic key shows filled in and ripples with the voice. */
    var listening = false
        set(on) { if (field != on) { field = on; relabel(); invalidate() } }

    private var voicePulse = 1f

    /** One loudness reading from the speech service: the mic drop pulses, louder voice, bigger pulse. */
    fun voiceLevel(rmsDb: Float) {
        val k = keys.firstOrNull { it.def.kind == Kind.MIC } ?: return
        val level = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        if (level < 0.12f) return
        voicePulse = -voicePulse
        k.stir(voicePulse * level * 2.6f)
        invalidate()
    }

    /** The glass background (photo or night, with beads), for the emoji panel to stand on. */
    val backdrop: Bitmap? get() = bg

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutKeys(w)
        buildBackground()
        relabel()
    }

    private fun layoutKeys(width: Int) {
        val pad = 4 * dp; val gap = 6 * dp
        val tenUnit = (width - pad * 2 - gap * 9) / 10f
        var y = headroom + 4 * dp
        val all = ArrayList<Droplet>(); val bands = ArrayList<Triple<Float, Float, List<Droplet>>>()
        for (row in rows) {
            val rowH = row.heightDp * dp
            val units = row.keys.sumOf { it.width.toDouble() }.toFloat()
            val unit = if (row.inset) tenUnit else (width - pad * 2 - gap * (row.keys.size - 1)) / units
            var x = if (row.inset) (width - (unit * units + gap * (row.keys.size - 1))) / 2f else pad
            val rowKeys = row.keys.map { def ->
                val w = unit * def.width
                Droplet(def).also { k ->
                    k.cx = x + w / 2f; k.cy = y + rowH / 2f; k.w = w; k.h = rowH - 10 * dp
                    x += w + gap
                }
            }
            all += rowKeys; bands += Triple(y, y + rowH, rowKeys)
            y += rowH
        }
        // one light for the whole board, above and left, so every highlight agrees
        val lightX = width * 0.15f; val lightY = headroom - bodyHeight * 0.45f
        for (k in all) {
            val lx = lightX - k.cx; val ly = lightY - k.cy; val l = hypot(lx, ly)
            k.lightX = lx / l; k.lightY = ly / l
            k.leanPx = 1.8f * dp
        }
        keys = all; rowBands = bands
        rimShaders = all.associateWith { painter.rimShaderFor(it) }
        relabel()
    }

    // ---------------------------------------------------------------- drawing

    private class Ripple(val x: Float, val y: Float, val rx: Float, val ry: Float, val t0: Long)
    private val ripples = ArrayList<Ripple>()
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** The bubble that rises above a held letter, showing it large. */
    private class Preview(
        val drop: Droplet, val key: Droplet, val rim: Shader, val label: KeyLabel, val born: Long,
        val baseW: Float, val baseH: Float, val bottom: Float, var poppedAt: Long = 0L,
    )
    private var preview: Preview? = null
    private val previewLayer = Paint()

    private var lastFrameNs = 0L

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 1 / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0f, 0.033f)
        lastFrameNs = now
        var animating = false
        for (k in keys) if (k.step(dt)) animating = true

        val w = water
        if (w != null) {
            val pv = preview
            val drops = if (pv != null && sizePreview(pv, SystemClock.uptimeMillis(), dt)) keys + pv.drop else { preview = null; keys }
            w.prepare(drops)
            for (k in keys) if (!k.resting || k.down) fillAround(w, c, k)
            preview?.let { fillAround(w, c, it.drop) }
            drawRipples(c)
            preview?.let { drawPreviewLabel(c, it); animating = true }
            if (ripples.isNotEmpty()) animating = true
            if (animating) postInvalidateOnAnimation() else lastFrameNs = 0L
            return
        }

        bg?.let { c.drawBitmap(it, 0f, headroom.toFloat(), null) }

        drawRipples(c)
        if (ripples.isNotEmpty()) animating = true

        for (k in keys) painter.draw(c, k, rimShaders.getValue(k), labels.getValue(k), labelSizes.getValue(k))

        val ms = SystemClock.uptimeMillis()
        preview?.let { pv ->
            if (drawPreview(c, pv, ms, dt)) animating = true else preview = null
        }

        if (animating) postInvalidateOnAnimation() else lastFrameNs = 0L
    }

    private fun drawRipples(c: Canvas) {
        val ms = SystemClock.uptimeMillis()
        ripples.removeAll { ms - it.t0 > 700 }
        for (r in ripples) for (lag in longArrayOf(0, 90)) {
            val t = (ms - r.t0 - lag) / 560f
            if (t !in 0f..1f) continue
            val e = 1f - (1f - t).pow(3)
            ripplePaint.strokeWidth = 1.4f * dp
            ripplePaint.color = Color.argb((0.32f * (1 - t) * (if (lag > 0) 0.6f else 1f) * 255).toInt(), 170, 225, 255)
            val g = 0.55f + e * 0.9f
            c.drawOval(r.x - r.rx * g, r.y - r.ry * g, r.x + r.rx * g, r.y + r.ry * g, ripplePaint)
        }
    }

    /** Shade the patch a moving drop can reach: its overshoot above, its shadow below, its wobble to the sides. */
    private fun fillAround(w: WaterShader, c: Canvas, k: Droplet) {
        val dx = k.w * 0.25f + 16 * dp
        w.fill(c, k.cx - k.w / 2f - dx, k.cy - k.h / 2f - k.h * 0.35f - 16 * dp, k.cx + k.w / 2f + dx, k.cy + k.h / 2f + 22 * dp)
    }

    /** How big the pop-up bubble is right now: it rises with a small overshoot, then swells and pops. */
    private fun previewScale(pv: Preview, ms: Long): Float? {
        val grow = ((ms - pv.born) / 110f).coerceIn(0f, 1f)
        var scale = 0.35f + 0.65f * (1f - (1f - grow).pow(3) * (1f + 2.2f * grow))
        if (pv.poppedAt > 0) {
            val t = (ms - pv.poppedAt) / 120f
            if (t >= 1f) return null
            scale *= 1f + 0.18f * t
        }
        return scale
    }

    /** Water path: the bubble is one more drop in the shader, resized in place. False once it has popped. */
    private fun sizePreview(pv: Preview, ms: Long, dt: Float): Boolean {
        val scale = previewScale(pv, ms) ?: return false
        val d = pv.drop
        d.step(dt)
        d.w = pv.baseW * scale; d.h = pv.baseH * scale
        d.cy = pv.bottom - d.h / 2f
        return true
    }

    private val previewText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private fun drawPreviewLabel(c: Canvas, pv: Preview) {
        val l = pv.label as? KeyLabel.Text ?: return
        val d = pv.drop
        previewText.textSize = 32 * dp * (d.h / pv.baseH)
        val y = d.cy - (previewText.ascent() + previewText.descent()) / 2f
        previewText.color = Color.argb(140, 0, 25, 60); c.drawText(l.text, d.cx, y + 1.5f * dp, previewText)
        previewText.color = Color.argb(245, 240, 250, 255); c.drawText(l.text, d.cx, y, previewText)
    }

    /** Returns false once the popped bubble has faded out. */
    private fun drawPreview(c: Canvas, pv: Preview, ms: Long, dt: Float): Boolean {
        val d = pv.drop
        pv.drop.step(dt)
        val scale = previewScale(pv, ms) ?: return false
        val alpha = if (pv.poppedAt > 0) 1f - (ms - pv.poppedAt) / 120f else 1f
        c.save()
        c.scale(scale, scale, d.cx, d.cy + d.h / 2f)
        val layered = alpha < 1f
        if (layered) { previewLayer.alpha = (alpha * 255).toInt(); c.saveLayer(null, previewLayer) }
        painter.draw(c, d, pv.rim, pv.label, 32 * dp)
        if (layered) c.restore()
        c.restore()
        return true
    }

    private fun labelFor(def: KeyDef): KeyLabel = when (def.kind) {
        Kind.CHAR -> KeyLabel.Text(if (page == Page.LETTERS && shift != Shift.OFF) def.label.uppercase() else def.label)
        Kind.SHIFT -> KeyLabel.Icon(when (shift) { Shift.OFF -> Icons.Glyph.SHIFT; Shift.ONE -> Icons.Glyph.SHIFT_ONE; Shift.LOCK -> Icons.Glyph.CAPS_LOCK })
        Kind.DELETE -> KeyLabel.Icon(Icons.Glyph.DELETE)
        Kind.ENTER -> enterLabel
        Kind.EMOJI -> KeyLabel.Icon(Icons.Glyph.SMILEY)
        Kind.MIC -> KeyLabel.Icon(if (listening) Icons.Glyph.MIC_ON else Icons.Glyph.MIC)
        Kind.SPACE -> KeyLabel.Text("")
        Kind.SYMBOLS, Kind.LETTERS -> KeyLabel.Text(def.label)
    }

    private fun labelSize(k: Droplet): Float = when {
        k.def.kind == Kind.CHAR && k.h < 36 * dp -> 17 * dp
        k.def.kind == Kind.CHAR -> 23 * dp
        labels[k] is KeyLabel.Icon -> 20 * dp
        else -> 14 * dp
    }

    // ---------------------------------------------------------------- touch

    private val held = HashMap<Int, Droplet>()
    private val handler = Handler(Looper.getMainLooper())
    private val repeatDelete = object : Runnable {
        override fun run() {
            listener.onKey(KeyDef("delete", Kind.DELETE))
            handler.postDelayed(this, 60)
        }
    }

    /** One finger holding one function key; fires once, after [LONG_PRESS_MS]. */
    private var longHeld: Droplet? = null
    private var longFired: Droplet? = null
    private val longPress = Runnable {
        val k = longHeld ?: return@Runnable
        if (listener.onLongPress(k.def)) {
            longFired = k
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun keyAt(x: Float, y: Float): Droplet? {
        if (y < headroom || y > height - navInset) return null   // the system's button strip is not a key
        val band = rowBands.firstOrNull { y < it.second } ?: rowBands.lastOrNull() ?: return null
        return band.third.minByOrNull { abs(it.cx - x) - it.w / 2f }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                // a new finger commits whatever the others were holding, so fast typing never drops letters
                for (other in held.keys.toList()) if (other != id) up(other, commit = true)
                val k = keyAt(e.getX(i), e.getY(i)) ?: return true
                held[id] = k
                down(k, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i); val cur = held[id] ?: continue
                if (cur.def.kind == Kind.DELETE) continue
                val k = keyAt(e.getX(i), e.getY(i)) ?: continue
                if (k !== cur) {           // slid onto a neighbour: it takes over, nothing typed yet
                    cur.release(); held[id] = k
                    handler.removeCallbacks(longPress); longHeld = null
                    down(k, e.getX(i), e.getY(i), slide = true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(e.getPointerId(e.actionIndex), commit = true)
            MotionEvent.ACTION_CANCEL -> releaseAll(commit = false)
        }
        return true
    }

    private fun down(k: Droplet, x: Float, y: Float, slide: Boolean = false) {
        k.press(x, y)
        if (!slide) {
            for (n in keys) if (n !== k && hypot(n.cx - k.cx, n.cy - k.cy) < k.w * 1.6f + 20 * dp) n.stir(1.2f)
            ripples += Ripple(k.cx, k.cy, k.w / 2f, k.h / 2f, SystemClock.uptimeMillis())
            listener.onPressFeedback(k.def)
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        showPreview(k)
        if (k.def.kind == Kind.DELETE) {
            listener.onKey(k.def)             // delete acts on touch, then repeats while held
            handler.postDelayed(repeatDelete, 420)
        } else if (k.def.isFunction && !slide) {
            longHeld = k; longFired = null
            handler.postDelayed(longPress, LONG_PRESS_MS)
        }
        invalidate()
    }

    private fun up(id: Int, commit: Boolean) {
        val k = held.remove(id) ?: return
        k.release()
        handler.removeCallbacks(repeatDelete)
        handler.removeCallbacks(longPress)
        val consumed = longFired === k
        longHeld = null; longFired = null
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_RELEASE)
        preview?.takeIf { it.key === k }?.poppedAt = SystemClock.uptimeMillis()
        if (commit && !consumed && k.def.kind != Kind.DELETE) listener.onKey(k.def)
        invalidate()
    }

    private fun releaseAll(commit: Boolean) {
        for (id in held.keys.toList()) up(id, commit)
        preview = null
    }

    private fun showPreview(k: Droplet) {
        if (k.def.kind != Kind.CHAR) { preview = null; return }
        val pw = maxOf(k.w * 1.3f, 50 * dp); val ph = 60 * dp
        val d = Droplet(k.def).apply {
            w = pw; h = ph
            cx = k.cx.coerceIn(pw / 2f + 4 * dp, width - pw / 2f - 4 * dp)
            cy = k.cy - k.h / 2f - 8 * dp - ph / 2f
            lightX = k.lightX; lightY = k.lightY; leanPx = k.leanPx
            stir(-5f)                         // it arrives stretched and settles
        }
        preview = Preview(d, k, painter.rimShaderFor(d), labelFor(k.def), SystemClock.uptimeMillis(), pw, ph, d.cy + ph / 2f)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(repeatDelete)
        handler.removeCallbacks(longPress); longHeld = null; longFired = null
        held.clear(); preview = null
    }

    private companion object { const val LONG_PRESS_MS = 450L }
}
