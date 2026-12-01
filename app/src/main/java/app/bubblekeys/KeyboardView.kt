package app.bubblekeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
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
import kotlin.random.Random

enum class Shift { OFF, ONE, LOCK }

@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onKey(def: KeyDef)
        fun onPressFeedback(def: KeyDef)
    }

    private val dp = resources.displayMetrics.density
    private val painter = DropletPainter(dp)

    /** Transparent band above the keys: room for the pop-up bubble and the upward overshoot. Not touchable. */
    val headroom = (76 * dp).toInt()
    private var navInset = 0

    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var offerSwitch = false
    private var enterLabel: KeyLabel = KeyLabel.Icon(Icons.Glyph.ENTER)

    private var rows: List<RowDef> = Layouts.rows(page, offerSwitch)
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
            val bottom = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            if (bottom != navInset) { navInset = bottom; requestLayout() }
            insets
        }
    }

    fun configure(page: Page, shift: Shift, enterLabel: KeyLabel, offerSwitch: Boolean) {
        val relayout = page != this.page || offerSwitch != this.offerSwitch
        this.page = page; this.shift = shift; this.enterLabel = enterLabel; this.offerSwitch = offerSwitch
        if (relayout) {
            rows = Layouts.rows(page, offerSwitch)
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
    }

    // ---------------------------------------------------------------- layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), headroom + bodyHeight + navInset)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutKeys(w)
        bg?.recycle()
        bg = buildBackground(w, h - headroom)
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

    private fun buildBackground(w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.rgb(12, 29, 49), Color.rgb(4, 10, 19), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = RadialGradient(w * 0.25f, -h * 0.2f, h * 1.6f, Color.argb(56, 70, 140, 220), Color.argb(0, 70, 140, 220), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        // condensation: tiny still droplets on the glass behind the keys
        val rnd = Random(7)
        repeat((w * h / (2600 * dp * dp)).toInt().coerceIn(80, 260)) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
            val s = (0.6f + rnd.nextFloat().pow(3) * 2.6f) * dp
            p.color = Color.argb(90, 0, 6, 16); c.drawOval(x - s, y - s * 0.9f + s * 0.35f, x + s, y + s * 0.9f + s * 0.35f, p)
            p.color = Color.argb(26, 150, 210, 255); c.drawOval(x - s, y - s * 0.9f, x + s, y + s * 0.9f, p)
            p.color = Color.argb(115, 255, 255, 255); c.drawCircle(x - s * 0.35f, y - s * 0.35f, s * 0.22f, p)
        }
        // the glass edge where the keyboard meets the app
        p.color = Color.argb(60, 160, 215, 255); c.drawRect(0f, 0f, w.toFloat(), dp * 0.75f, p)
        return bmp
    }

    // ---------------------------------------------------------------- drawing

    private class Ripple(val x: Float, val y: Float, val rx: Float, val ry: Float, val t0: Long)
    private val ripples = ArrayList<Ripple>()
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** The bubble that rises above a held letter, showing it large. */
    private class Preview(val drop: Droplet, val key: Droplet, val rim: Shader, val label: KeyLabel, val born: Long, var poppedAt: Long = 0L)
    private var preview: Preview? = null
    private val previewLayer = Paint()

    private var lastFrameNs = 0L

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 1 / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0f, 0.033f)
        lastFrameNs = now
        var animating = false
        for (k in keys) if (k.step(dt)) animating = true

        bg?.let { c.drawBitmap(it, 0f, headroom.toFloat(), null) }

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
        if (ripples.isNotEmpty()) animating = true

        for (k in keys) painter.draw(c, k, rimShaders.getValue(k), labels.getValue(k), labelSizes.getValue(k))

        preview?.let { pv ->
            if (drawPreview(c, pv, ms, dt)) animating = true else preview = null
        }

        if (animating) postInvalidateOnAnimation() else lastFrameNs = 0L
    }

    /** Returns false once the popped bubble has faded out. */
    private fun drawPreview(c: Canvas, pv: Preview, ms: Long, dt: Float): Boolean {
        val d = pv.drop
        pv.drop.step(dt)
        val grow = ((ms - pv.born) / 110f).coerceIn(0f, 1f)
        val rise = 1f - (1f - grow).pow(3) * (1f + 2.2f * grow) // eases in with a small overshoot
        var scale = 0.35f + 0.65f * rise
        var alpha = 1f
        if (pv.poppedAt > 0) {
            val t = (ms - pv.poppedAt) / 120f
            if (t >= 1f) return false
            scale *= 1f + 0.18f * t; alpha = 1f - t
        }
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
        Kind.SWITCH_IME -> KeyLabel.Icon(Icons.Glyph.GLOBE)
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

    private fun keyAt(x: Float, y: Float): Droplet? {
        if (y < headroom) return null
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
        }
        invalidate()
    }

    private fun up(id: Int, commit: Boolean) {
        val k = held.remove(id) ?: return
        k.release()
        handler.removeCallbacks(repeatDelete)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_RELEASE)
        preview?.takeIf { it.key === k }?.poppedAt = SystemClock.uptimeMillis()
        if (commit && k.def.kind != Kind.DELETE) listener.onKey(k.def)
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
        preview = Preview(d, k, painter.rimShaderFor(d), labelFor(k.def), SystemClock.uptimeMillis())
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(repeatDelete)
        held.clear(); preview = null
    }
}
