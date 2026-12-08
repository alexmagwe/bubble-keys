package app.bubblekeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The emoji page: category tabs on top, one long grid you scroll or flick through, and ABC / space / delete
 * along the bottom. It stands where the keys stand, the same height, over the same glass background,
 * and a tapped emoji pops like a small bubble.
 */
@SuppressLint("ViewConstructor")
class EmojiPanel(context: Context, private val kb: KeyboardView, private val listener: Listener) : View(context) {

    interface Listener {
        fun onEmoji(e: String)
        fun onKey(def: KeyDef)
        fun onPressFeedback(def: KeyDef)
    }

    private val dp = resources.displayMetrics.density
    private class Section(val name: String, val tab: String, val items: List<String>, var top: Float = 0f)

    private var sections: List<Section> = emptyList()
    private var contentH = 0f
    private var pos = 0f                      // how far the grid is scrolled, px
    private var cols = 9
    private var cell = 0f
    private val headerH = 26 * dp
    private val tabsH = 42 * dp
    private val barH = 54 * dp

    private val scroller = OverScroller(context)
    private var velocity: VelocityTracker? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())

    // touch
    private var downX = 0f; private var downY = 0f; private var lastY = 0f
    private var dragging = false
    private var downTarget: Target? = null
    private var popItem: String? = null; private var popX = 0f; private var popY = 0f; private var popAt = 0L

    private sealed class Target {
        class Emoji(val e: String, val x: Float, val y: Float) : Target()
        class Tab(val i: Int) : Target()
        class Bar(val def: KeyDef) : Target()
    }

    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.5f * dp; color = Color.argb(170, 200, 228, 250); letterSpacing = 0.06f }
    private val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(62, 120, 190, 255) }
    private val pillDown = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 150, 210, 255) }
    private val pillEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1 * dp; color = Color.argb(140, 170, 225, 255) }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15 * dp; textAlign = Paint.Align.CENTER }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.8f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dim = Paint().apply { color = Color.argb(70, 2, 8, 18) }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = RectF()

    private val gridTop get() = kb.headroom + tabsH
    private val barTop get() = height - kb.navInset - barH
    private val gridH get() = barTop - gridTop

    /** Called each time the panel opens: recents move only then, never under the finger. */
    fun open() {
        val groups = Emojis.groups(context)
        val recent = Emojis.recents(context)
        sections = buildList {
            if (recent.isNotEmpty()) add(Section("RECENT", Emojis.RECENT_TAB, recent))
            groups.forEach { add(Section(it.name.uppercase(), it.tab, it.items)) }
        }
        pos = 0f; scroller.forceFinished(true)
        relayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), kb.fullHeight)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = relayout()

    private fun relayout() {
        if (width <= 0) return
        cols = max(8, (width / (44 * dp)).toInt())
        cell = (width - 8 * dp) / cols
        emojiPaint.textSize = cell * 0.6f
        var y = 0f
        for (s in sections) {
            s.top = y
            y += headerH + ((s.items.size + cols - 1) / cols) * cell
        }
        contentH = y + 8 * dp
        pos = pos.coerceIn(0f, maxPos())
    }

    private fun maxPos() = max(0f, contentH - gridH)

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val top = kb.headroom.toFloat()
        val bottom = (height - kb.navInset).toFloat()
        val bg = kb.backdrop
        if (bg != null) c.drawBitmap(bg, 0f, top, null) else c.drawColor(Color.rgb(8, 22, 38))
        c.drawRect(0f, top, width.toFloat(), height.toFloat(), dim)

        drawGrid(c)
        drawTabs(c, top)
        drawBar(c, bottom)

        if (scroller.computeScrollOffset()) { pos = scroller.currY.toFloat().coerceIn(0f, maxPos()); postInvalidateOnAnimation() }
        if (popItem != null && SystemClock.uptimeMillis() - popAt > 450) popItem = null   // scrolled away mid-pop
        if (popItem != null) postInvalidateOnAnimation()
    }

    private fun drawGrid(c: Canvas) {
        c.save()
        c.clipRect(0f, gridTop, width.toFloat(), barTop.toFloat())
        val viewTop = pos; val viewBottom = pos + gridH
        val fm = emojiPaint.fontMetrics
        val base = -(fm.ascent + fm.descent) / 2f
        for (s in sections) {
            val rows = (s.items.size + cols - 1) / cols
            val sBottom = s.top + headerH + rows * cell
            if (sBottom < viewTop || s.top > viewBottom) continue
            val y0 = gridTop + s.top - pos
            c.drawText(s.name, 12 * dp, y0 + headerH - 8 * dp, headerPaint)
            val firstRow = max(0, ((viewTop - s.top - headerH) / cell).toInt())
            val lastRow = min(rows - 1, ((viewBottom - s.top - headerH) / cell).toInt())
            for (r in firstRow..lastRow) for (col in 0 until cols) {
                val i = r * cols + col
                if (i >= s.items.size) break
                val e = s.items[i]
                val cx = 4 * dp + (col + 0.5f) * cell
                val cy = y0 + headerH + (r + 0.5f) * cell
                if (e === popItem && abs(cx - popX) < 1 && abs(cy - popY) < cell) drawPop(c, e, cx, cy, base)
                else c.drawText(e, cx, cy + base, emojiPaint)
            }
        }
        c.restore()
    }

    /** The tapped emoji swells and wobbles back, over a small water bubble that fades. */
    private fun drawPop(c: Canvas, e: String, cx: Float, cy: Float, base: Float) {
        val t = (SystemClock.uptimeMillis() - popAt) / 1000f
        if (t > 0.45f) { popItem = null; c.drawText(e, cx, cy + base, emojiPaint); return }
        val k = 1f + 0.38f * exp(-t * 9f) * sin(t * 30f + 1.2f)
        val a = ((1f - t / 0.45f) * 120).toInt()
        val r = cell * 0.55f * (1f + t)
        bubble.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.3f,
            intArrayOf(Color.argb(a, 230, 248, 255), Color.argb(a / 3, 120, 200, 255), Color.argb(0, 120, 200, 255)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, bubble)
        c.save(); c.scale(k, k, cx, cy); c.drawText(e, cx, cy + base, emojiPaint); c.restore()
    }

    private fun activeTab(): Int {
        var a = 0
        sections.forEachIndexed { i, s -> if (s.top <= pos + 2) a = i }
        return if (pos >= maxPos() - 1 && maxPos() > 0) sections.lastIndex else a
    }

    private fun tabW() = width.toFloat() / max(1, sections.size)

    private fun drawTabs(c: Canvas, top: Float) {
        if (sections.isEmpty()) return
        val w = tabW(); val active = activeTab()
        val old = emojiPaint.textSize
        emojiPaint.textSize = min(22 * dp, w * 0.55f)
        val fm = emojiPaint.fontMetrics
        val cy = top + tabsH / 2f
        sections.forEachIndexed { i, s ->
            val cx = (i + 0.5f) * w
            if (i == active) {
                tmp.set(cx - w * 0.42f, cy - 15 * dp, cx + w * 0.42f, cy + 15 * dp)
                c.drawRoundRect(tmp, 15 * dp, 15 * dp, pillFill); c.drawRoundRect(tmp, 15 * dp, 15 * dp, pillEdge)
            }
            emojiPaint.alpha = if (i == active) 255 else 150
            c.drawText(s.tab, cx, cy - (fm.ascent + fm.descent) / 2f, emojiPaint)
        }
        emojiPaint.alpha = 255; emojiPaint.textSize = old
    }

    private val barKeys = listOf(KeyDef("ABC", Kind.LETTERS, 1.45f), KeyDef("space", Kind.SPACE, 5f), KeyDef("delete", Kind.DELETE, 1.45f))

    private fun barRect(i: Int, out: RectF) {
        val pad = 4 * dp; val gap = 6 * dp
        val unit = (width - pad * 2 - gap * (barKeys.size - 1)) / barKeys.sumOf { it.width.toDouble() }.toFloat()
        var x = pad
        for (j in 0 until i) x += unit * barKeys[j].width + gap
        out.set(x, barTop + 5 * dp, x + unit * barKeys[i].width, barTop + barH - 5 * dp)
    }

    private fun drawBar(c: Canvas, bottom: Float) {
        val held = (downTarget as? Target.Bar)?.def
        for (i in barKeys.indices) {
            barRect(i, tmp)
            val def = barKeys[i]
            val rr = tmp.height() / 2f
            c.drawRoundRect(tmp, rr, rr, if (def === held) pillDown else pillFill)
            c.drawRoundRect(tmp, rr, rr, pillEdge)
            when (def.kind) {
                Kind.DELETE -> { c.save(); c.translate(tmp.centerX(), tmp.centerY()); Icons.draw(c, Icons.Glyph.DELETE, 10 * dp, iconPaint); c.restore() }
                Kind.LETTERS -> c.drawText(def.label, tmp.centerX(), tmp.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f, labelPaint)
                else -> {}
            }
        }
    }

    // ---------------------------------------------------------------- touch

    private fun targetAt(x: Float, y: Float): Target? {
        if (y < kb.headroom || y > height - kb.navInset) return null
        if (y < gridTop) return if (sections.isEmpty()) null else Target.Tab((x / tabW()).toInt().coerceIn(0, sections.lastIndex))
        if (y >= barTop) {
            for (i in barKeys.indices) { barRect(i, tmp); if (x >= tmp.left - 3 * dp && x <= tmp.right + 3 * dp) return Target.Bar(barKeys[i]) }
            return null
        }
        val cy = y - gridTop + pos
        val s = sections.lastOrNull { it.top <= cy } ?: return null
        val inRow = cy - s.top - headerH
        if (inRow < 0) return null
        val r = (inRow / cell).toInt(); val col = ((x - 4 * dp) / cell).toInt().coerceIn(0, cols - 1)
        val e = s.items.getOrNull(r * cols + col) ?: return null
        return Target.Emoji(e, 4 * dp + (col + 0.5f) * cell, gridTop + s.top - pos + headerH + (r + 0.5f) * cell)
    }

    private val repeat = object : Runnable {
        override fun run() {
            val t = downTarget as? Target.Bar ?: return
            if (t.def.kind != Kind.DELETE) return
            listener.onKey(t.def)
            handler.postDelayed(this, 60)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val t = targetAt(ev.x, ev.y) ?: return false
                downX = ev.x; downY = ev.y; lastY = ev.y; dragging = false; downTarget = t
                scroller.forceFinished(true)
                velocity?.recycle(); velocity = VelocityTracker.obtain().also { it.addMovement(ev) }
                if (t is Target.Bar) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener.onPressFeedback(t.def)
                    if (t.def.kind == Kind.DELETE) handler.postDelayed(repeat, 420)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(ev)
                if (downTarget is Target.Emoji || dragging) {
                    if (!dragging && abs(ev.y - downY) > slop) { dragging = true; downTarget = null }
                    if (dragging) { pos = (pos - (ev.y - lastY)).coerceIn(0f, maxPos()); invalidate() }
                }
                lastY = ev.y
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(repeat)
                val t = downTarget; downTarget = null
                if (dragging) {
                    velocity?.let { v ->
                        v.addMovement(ev); v.computeCurrentVelocity(1000)
                        scroller.fling(0, pos.toInt(), 0, -v.yVelocity.toInt(), 0, 0, 0, maxPos().toInt())
                    }
                } else when (t) {
                    is Target.Emoji -> {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        listener.onPressFeedback(KeyDef(t.e))
                        listener.onEmoji(t.e)
                        Emojis.remember(context, t.e)
                        popItem = t.e; popX = t.x; popY = t.y; popAt = SystemClock.uptimeMillis()
                    }
                    is Target.Tab -> sections.getOrNull(t.i)?.let { s ->
                        scroller.forceFinished(true)
                        val to = s.top.coerceAtMost(maxPos())
                        scroller.startScroll(0, pos.toInt(), 0, (to - pos).toInt(), 260)
                    }
                    is Target.Bar -> if (t.def.kind != Kind.DELETE || SystemClock.uptimeMillis() - ev.downTime < 420) listener.onKey(t.def)
                    null -> {}
                }
                velocity?.recycle(); velocity = null; dragging = false
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(repeat); downTarget = null; dragging = false
                velocity?.recycle(); velocity = null; invalidate()
            }
        }
        return true
    }
}
