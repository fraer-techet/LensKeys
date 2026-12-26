package com.p1dor.lenskeys

import android.graphics.*
import android.os.Build
import android.util.Log
import android.annotation.TargetApi

/** Параметры стекла из настроек (пиксели и доли) */
class GlassParams(p: Prefs, d: Float) {
    val refraction = p.int("refr", 18) * d
    val bevel = p.int("bevel", 14) * d
    val dispersion = p.int("disp", 35) / 100f * 0.35f
    val frost = p.int("frost", 30) / 100f
    val tint = p.int("tint", 18) / 100f
    val specular = p.int("spec", 60) / 100f
    val zoom = p.int("zoom", 135) / 100f
    val lensSize = p.int("lenssize", 100) / 100f
}

private const val SDF = """
float sdf(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
float2 normal(float2 p, float2 b, float r) {
    float2 g = float2(
        sdf(p + float2(1.0, 0.0), b, r) - sdf(p - float2(1.0, 0.0), b, r),
        sdf(p + float2(0.0, 1.0), b, r) - sdf(p - float2(0.0, 1.0), b, r));
    return g / max(length(g), 0.0001);
}
"""

/** Стеклянная клавиша: преломляет фон у кромки, с дисперсией и бликом */
private const val KEY_AGSL = """
uniform shader sharp;
uniform shader soft;
uniform float2 center;
uniform float2 halfSize;
uniform float radius;
uniform float bevel;
uniform float refraction;
uniform float dispersion;
uniform float frost;
uniform float specular;
uniform float press;
uniform float4 tint;
$SDF
float3 back(float2 uv) {
    return mix(float3(sharp.eval(uv).rgb), float3(soft.eval(uv).rgb), frost);
}
half4 main(float2 coord) {
    float2 p = coord - center;
    float d = sdf(p, halfSize, radius);
    float a = clamp(0.5 - d, 0.0, 1.0);
    if (a <= 0.0) return half4(0.0);
    float2 n = normal(p, halfSize, radius);
    float t = clamp(1.0 + d / bevel, 0.0, 1.0);
    float2 off = -n * t * t * refraction * (1.0 + press) - p * 0.12 * press;
    float2 uv = coord + off;
    float2 ca = off * dispersion;
    float3 col = float3(back(uv + ca).r, back(uv).g, back(uv - ca).b);
    col = mix(col, tint.rgb, tint.a + press * 0.08);
    float facing = abs(dot(n, float2(-0.5547, -0.8321)));
    float rim = smoothstep(-2.5, -0.2, d);
    float glow = t * t * t;
    col += (rim * (0.12 + 0.88 * pow(facing, 3.0)) + glow * facing * 0.18) * specular;
    col += press * 0.07;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a));
}
"""

/** Жидкая капля-лупа поверх клавиатуры: увеличивает и преломляет всё под собой */
private const val LENS_AGSL = """
uniform shader content;
uniform float2 center;
uniform float2 source;
uniform float2 halfSize;
uniform float radius;
uniform float bevel;
uniform float refraction;
uniform float dispersion;
uniform float zoom;
uniform float specular;
uniform float opacity;
$SDF
half4 main(float2 coord) {
    float2 p = coord - center;
    float d = sdf(p, halfSize, radius);
    float a = clamp(0.5 - d, 0.0, 1.0) * opacity;
    if (a <= 0.0) return half4(0.0);
    float2 n = normal(p, halfSize, radius);
    float t = clamp(1.0 + d / bevel, 0.0, 1.0);
    float2 off = -n * t * t * refraction * 1.6;
    float2 uv = source + p / zoom + off;
    float2 ca = off * dispersion;
    float3 col = float3(content.eval(uv + ca).r, content.eval(uv).g, content.eval(uv - ca).b);
    float facing = abs(dot(n, float2(-0.5547, -0.8321)));
    float rim = smoothstep(-3.0, -0.2, d);
    col += rim * (0.18 + 0.82 * pow(facing, 2.0)) * specular + t * t * facing * 0.14 * specular + 0.04;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a));
}
"""

@TargetApi(33)
class Glass {
    private val key = RuntimeShader(KEY_AGSL.replace("\$SDF", SDF))
    private val lens = RuntimeShader(LENS_AGSL.replace("\$SDF", SDF))
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = key }
    private val scene = RenderNode("scene")
    private val drop = RenderNode("drop")

    fun backdrop(sharp: Bitmap, soft: Bitmap) {
        key.setInputShader("sharp", BitmapShader(sharp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR))
        key.setInputShader("soft", BitmapShader(soft, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR))
    }

    fun key(c: Canvas, r: RectF, radius: Float, g: GlassParams, tint: Int, press: Float) {
        val rad = minOf(radius, r.width() / 2, r.height() / 2)
        key.setFloatUniform("center", r.centerX(), r.centerY())
        key.setFloatUniform("halfSize", r.width() / 2, r.height() / 2)
        key.setFloatUniform("radius", rad)
        key.setFloatUniform("bevel", minOf(g.bevel, r.height() / 2).coerceAtLeast(1f))
        key.setFloatUniform("refraction", g.refraction)
        key.setFloatUniform("dispersion", g.dispersion)
        key.setFloatUniform("frost", g.frost)
        key.setFloatUniform("specular", g.specular)
        key.setFloatUniform("press", press)
        key.setFloatUniform("tint", Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f, Color.alpha(tint) / 255f)
        c.drawRect(r.left - 1, r.top - 1, r.right + 1, r.bottom + 1, keyPaint)
    }

    /** Записывает клавиатуру в слой, чтобы капля могла преломлять и буквы */
    fun scene(c: Canvas, w: Int, h: Int, draw: (Canvas) -> Unit) {
        scene.setPosition(0, 0, w, h)
        val rc = scene.beginRecording()
        try { draw(rc) } finally { scene.endRecording() }
        c.drawRenderNode(scene)
    }

    /** box — где капля, (sx, sy) — какую точку клавиатуры она увеличивает */
    fun drop(c: Canvas, box: RectF, sx: Float, sy: Float, g: GlassParams, opacity: Float) {
        // слой захватывает и каплю, и источник
        val hw = box.width() / 2; val hh = box.height() / 2
        val l = (minOf(box.left, sx - hw) - g.bevel).toInt()
        val t = (minOf(box.top, sy - hh) - g.bevel).toInt()
        val r = (maxOf(box.right, sx + hw) + g.bevel).toInt()
        val b = (maxOf(box.bottom, sy + hh) + g.bevel).toInt()
        drop.setPosition(l, t, r, b)
        val rc = drop.beginRecording()
        try { rc.translate(-l.toFloat(), -t.toFloat()); rc.drawRenderNode(scene) } finally { drop.endRecording() }
        lens.setFloatUniform("center", box.centerX() - l, box.centerY() - t)
        lens.setFloatUniform("source", sx - l, sy - t)
        lens.setFloatUniform("halfSize", hw, hh)
        lens.setFloatUniform("radius", minOf(hw, hh))
        lens.setFloatUniform("bevel", minOf(g.bevel * 1.3f, hh).coerceAtLeast(1f))
        lens.setFloatUniform("refraction", g.refraction)
        lens.setFloatUniform("dispersion", g.dispersion)
        lens.setFloatUniform("zoom", g.zoom)
        lens.setFloatUniform("specular", g.specular)
        lens.setFloatUniform("opacity", opacity)
        drop.setRenderEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"))
        c.drawRenderNode(drop)
    }

    companion object {
        var status = "нужен Android 13+ (без него — упрощённое стекло без преломления)"
            private set
        fun create(): Glass? {
            if (Build.VERSION.SDK_INT < 33) return null
            return try {
                Glass().also { status = "AGSL-шейдер активен" }
            } catch (e: Exception) {
                status = "ошибка шейдера: ${e.message}"
                Log.e("LensKeys", "AGSL", e)
                null
            }
        }
    }
}
