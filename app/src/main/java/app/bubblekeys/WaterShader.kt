package app.bubblekeys

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.annotation.TargetApi

/**
 * Every key as a real dome of water, drawn in one pass over the whole keyboard (Android 13+).
 *
 * Each pixel finds its nearest key, builds that drop's deformed outline from the soft-body state
 * (squash, lean and the rim's Fourier terms from [Droplet.harmonics]), turns the distance to the
 * outline into a dome, and shades it: the background bent through the water per colour channel,
 * the label magnified underneath, a faint cyan absorption, an inner caustic, a fresnel reflection
 * of a room with a window, a dark refraction ring and bright skin at the rim, a sharp sun. Outside
 * the drop: its shadow and the light it focuses onto the glass. design/water-lab.html is the same
 * program in WebGL, for tuning the look in a browser.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
class WaterShader private constructor(private val dp: Float, private val shader: RuntimeShader) {

    private val paint = Paint().apply { shader = this@WaterShader.shader }
    private val a = FloatArray(MAX_KEYS * 4)
    private val b = FloatArray(MAX_KEYS * 4)
    private val h = FloatArray(MAX_KEYS * 12)
    private val tmp = FloatArray(1 + Droplet.HARM * 2)

    private var labels: Bitmap? = null
    private val labelCanvas = Canvas()
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val labelIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    /** The world behind the glass, and the label layer, both in view coordinates. */
    fun setBackground(bg: Bitmap, top: Float) {
        shader.setInputShader("uBg", BitmapShader(bg, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(0f, top) })
        })
        shader.setFloatUniform("uTop", top)
    }

    /** Redraw the labels layer: only when shift, page or the enter action changes. */
    fun setLabels(width: Int, height: Int, keys: List<Droplet>, labelOf: (Droplet) -> KeyLabel, sizeOf: (Droplet) -> Float) {
        var bmp = labels
        if (bmp == null || bmp.width != width || bmp.height != height) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
            labels = bmp
            labelCanvas.setBitmap(bmp)
        }
        labelCanvas.drawColor(0, PorterDuff.Mode.CLEAR)
        for (k in keys) {
            val size = sizeOf(k)
            when (val l = labelOf(k)) {
                is KeyLabel.Text -> {
                    labelText.textSize = size; labelText.isFakeBoldText = l.text.length > 1
                    labelCanvas.drawText(l.text, k.cx, k.cy - (labelText.ascent() + labelText.descent()) / 2f, labelText)
                }
                is KeyLabel.Icon -> {
                    labelIcon.strokeWidth = 1.9f * dp
                    labelCanvas.save(); labelCanvas.translate(k.cx, k.cy)
                    Icons.draw(labelCanvas, l.icon, size * 0.5f, labelIcon)
                    labelCanvas.restore()
                }
            }
        }
        shader.setInputShader("uLabel", BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
    }

    /** Load the drops' current shapes into the shader. [atRest] draws every key undisturbed. */
    fun prepare(keys: List<Droplet>, atRest: Boolean = false) {
        val n = minOf(keys.size, MAX_KEYS)
        for (i in 0 until n) {
            val k = keys[i]
            a[i * 4] = k.cx; a[i * 4 + 1] = k.cy; a[i * 4 + 2] = k.w / 2f; a[i * 4 + 3] = k.h / 2f
            if (atRest) java.util.Arrays.fill(tmp, 0f) else k.harmonics(tmp, 0)
            b[i * 4] = if (atRest) 0f else k.s; b[i * 4 + 1] = if (atRest) 0f else k.leanNow
            b[i * 4 + 2] = tmp[0]; b[i * 4 + 3] = 0f
            System.arraycopy(tmp, 1, h, i * 12, 12)
        }
        shader.setFloatUniform("uA", a)
        shader.setFloatUniform("uB", b)
        shader.setFloatUniform("uH", h)
        shader.setIntUniform("uN", n)
    }

    /** Shade one rectangle of the keyboard: background, shadows and drops, all composited. */
    fun fill(c: Canvas, l: Float, t: Float, r: Float, b: Float) = c.drawRect(l, t, r, b, paint)

    companion object {
        /** Room for the largest page in [Layouts], so a new key can never fall off the end. */
        val MAX_KEYS = Page.entries.maxOf { p -> Layouts.rows(p).sumOf { it.keys.size } }

        /** Null when the device can't build the shader; the caller keeps the Canvas painter. */
        fun create(dp: Float): WaterShader? = try {
            WaterShader(dp, RuntimeShader(AGSL).apply {
                setFloatUniform("uDp", dp)
                setFloatUniform("uLight", -0.55f, -0.83f)
            })
        } catch (e: RuntimeException) {
            Log.e("BubbleKeys", "water shader failed to build; using the painted look", e)
            null
        }

        private val AGSL = """
uniform shader uBg;
uniform shader uLabel;
uniform float uDp;
uniform float uTop;              // where the keyboard's glass starts; above it is see-through
uniform float2 uLight;           // toward the light, screen space, y down
uniform float4 uA[$MAX_KEYS];    // cx, cy, half w, half h
uniform float4 uB[$MAX_KEYS];    // squash, lean px, rim mean, unused
uniform float4 uH[${MAX_KEYS * 3}]; // rim harmonics 1..6, cos/sin pairs
uniform int uN;

// signed distance to the deformed drop, in px (negative inside)
float sdf(float2 p, float4 A, float4 B, float4 H0, float4 H1, float4 H2) {
    float2 q = p - A.xy;
    float a = A.z; float b = A.w; float s = B.x;
    float sx = 1.0 + 0.15 * s; float sy = 1.0 - 0.24 * s;
    float y0 = b + (q.y - b) / sy;                        // squash pivots on the base
    float x0 = (q.x - B.y * ((b - y0) / (2.0 * b))) / sx;   // lean toward the finger
    float2 u = float2(x0, y0);
    float r = min(a, b) * 0.66;
    float2 e = abs(u) - float2(a - r, b - r);
    float d = length(max(e, 0.0)) + min(max(e.x, e.y), 0.0) - r;
    // rim waves: cos/sin of k*angle by recurrence, no trig per harmonic
    float2 nu = float2(u.x / a, u.y / b);
    float len = max(length(nu), 1e-4);
    float c1 = nu.x / len; float s1 = nu.y / len;
    float c2 = c1 * c1 - s1 * s1; float s2 = 2.0 * s1 * c1;
    float c3 = c2 * c1 - s2 * s1; float s3 = s2 * c1 + c2 * s1;
    float c4 = c3 * c1 - s3 * s1; float s4 = s3 * c1 + c3 * s1;
    float c5 = c4 * c1 - s4 * s1; float s5 = s4 * c1 + c4 * s1;
    float c6 = c5 * c1 - s5 * s1; float s6 = s5 * c1 + c5 * s1;
    float w = B.z + H0.x * c1 + H0.y * s1 + H0.z * c2 + H0.w * s2
            + H1.x * c3 + H1.y * s3 + H1.z * c4 + H1.w * s4
            + H2.x * c5 + H2.y * s5 + H2.z * c6 + H2.w * s6;
    return d - min(a, b) * w;
}

half3 bg(float2 px) { return uBg.eval(float2(px.x, max(px.y, uTop + 1.0))).rgb; }

half3 env(float3 r, float2 L) {
    half3 sky = mix(half3(0.02, 0.05, 0.10), half3(0.35, 0.55, 0.80), smoothstep(-0.1, 0.9, -r.y));
    float3 box = normalize(float3(L * 0.9, 0.55));
    float c = dot(r, box);
    sky += half3(1.0, 0.99, 0.97) * smoothstep(0.80, 0.83, c) * 0.9;   // a window
    sky += half3(0.6, 0.8, 1.0) * pow(max(c, 0.0), 6.0) * 0.35;
    return sky;
}

half4 main(float2 p) {
    float4 A = float4(0.0); float4 B = float4(0.0);
    float4 H0 = float4(0.0); float4 H1 = float4(0.0); float4 H2 = float4(0.0);
    int best = -1; float bd = 1e9;
    for (int i = 0; i < $MAX_KEYS; i++) {
        if (i >= uN) break;
        float4 k = uA[i];
        float2 e = abs(p - k.xy) - k.zw;
        float d = length(max(e, 0.0)) + min(max(e.x, e.y), 0.0);
        if (d < bd) { bd = d; best = i; }
    }
    bool glass = p.y >= uTop;
    half4 outside = glass ? half4(bg(p), 1.0) : half4(0.0);
    if (best < 0 || bd > 26.0 * uDp) return outside;
    for (int i = 0; i < $MAX_KEYS; i++) {
        if (i == best) { A = uA[i]; B = uB[i]; H0 = uH[i * 3]; H1 = uH[i * 3 + 1]; H2 = uH[i * 3 + 2]; }
    }
    float a = A.z; float b = A.w; float m = min(a, b); float sq = max(B.x, 0.0);
    float2 L = normalize(uLight);
    half3 col = outside.rgb;

    // on the glass: a soft shadow away from the light, and light focused inside it
    float shadow = 0.0;
    if (glass) {
        float ds = sdf(p + L * 5.0 * uDp - float2(0.0, 5.0 * uDp), A, B, H0, H1, H2);
        shadow = 1.0 - smoothstep(-6.0 * uDp, 10.0 * uDp, ds);
        col *= 1.0 - 0.55 * shadow;
        float2 cq = (p - (A.xy - L * a * 0.30 + float2(0.0, b * 0.75))) / float2(a * 0.55, b * 0.22);
        col += half3(0.45, 0.85, 1.0) * exp(-dot(cq, cq)) * (0.22 + 0.45 * sq) * shadow;
    }

    float d = sdf(p, A, B, H0, H1, H2);
    if (d > 0.0) {
        if (!glass) return half4(0.0);
        col += half3(0.6, 0.85, 1.0) * 0.18 * (1.0 - smoothstep(0.0, 1.5 * uDp, d));
        return half4(col, 1.0);
    }

    // the drop: a dome of water
    float bevel = m * 0.95;
    float t = clamp(-d / bevel, 0.0, 1.0);
    float hgt = sqrt(1.0 - (1.0 - t) * (1.0 - t));
    float2 g = float2(sdf(p + float2(1.0, 0.0), A, B, H0, H1, H2) - d, sdf(p + float2(0.0, 1.0), A, B, H0, H1, H2) - d);
    float slope = (1.0 - t) / max(sqrt(1.0 - (1.0 - t) * (1.0 - t)), 0.06) / bevel;
    float H = m * 0.62;
    float3 n = normalize(float3(g * slope * H, 1.0));
    float3 V = float3(0.0, 0.0, 1.0);

    // refraction, a little apart per colour
    float depth = H * hgt + 8.0 * uDp;
    float3 I = float3(0.0, 0.0, -1.0);
    float3 rr = refract(I, n, 0.745); float3 rg = refract(I, n, 0.752); float3 rb = refract(I, n, 0.760);
    float2 offR = rr.xy / -rr.z * depth; float2 offG = rg.xy / -rg.z * depth; float2 offB = rb.xy / -rb.z * depth;
    half3 through = half3(bg(p + offR * 2.2).r, bg(p + offG * 2.2).g, bg(p + offB * 2.2).b);
    through = through * 1.35 + half3(0.02, 0.05, 0.09);

    // the letter under the water: magnified, bent, squashed with the drop
    float2 lq = p - A.xy; float sx = 1.0 + 0.15 * B.x; float sy = 1.0 - 0.24 * B.x;
    float2 lp = A.xy + float2(lq.x / sx, (b + (lq.y - b) / sy)) * 0.9 + offG * 0.45;
    float lab = uLabel.eval(lp).a;
    float labSh = uLabel.eval(lp - float2(0.0, 1.6 * uDp)).a;
    through = mix(through, through * 0.35, labSh * 0.6);
    through = mix(through, half3(0.94, 0.98, 1.0), lab * 0.95);

    half3 water = through * exp(-half3(0.35, 0.12, 0.05) * hgt * 0.8);

    float2 kq = (p - (A.xy - L * float2(a, b) * 0.42 + float2(0.0, b * 0.15))) / float2(a * 0.55, b * 0.38);
    water += half3(0.55, 0.92, 1.0) * exp(-dot(kq, kq)) * (0.30 + 0.45 * sq) * (1.0 - hgt * 0.4);

    float3 R = reflect(-V, n);
    float F = 0.02 + 0.98 * pow(1.0 - n.z, 5.0);
    water += env(R, L) * clamp(F * 1.2 + 0.06, 0.0, 0.85);

    water *= 1.0 - 0.45 * pow(1.0 - t, 7.0);
    float lit = max(dot(-normalize(g + 1e-5), L), 0.0);
    water += half3(0.7, 0.9, 1.0) * (1.0 - smoothstep(0.0, 1.6 * uDp, -d)) * (0.25 + 0.6 * lit);

    float3 Ls = normalize(float3(L, 0.75));
    float3 hv = normalize(Ls + V);
    water += half3(1.0) * pow(max(dot(n, hv), 0.0), 260.0) * 2.4;
    water += half3(0.75, 0.88, 1.0) * pow(max(dot(n, hv), 0.0), 22.0) * 0.18;

    float cover = clamp(-d + 0.5, 0.0, 1.0);
    if (!glass) return half4(water * cover, cover);       // the pop-up bubble floats over the app
    return half4(mix(col, water, cover), 1.0);
}
"""
    }
}
