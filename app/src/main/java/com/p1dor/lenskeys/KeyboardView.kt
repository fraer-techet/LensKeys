package com.p1dor.lenskeys

import android.content.Context
import android.graphics.*
import android.media.AudioManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

interface KeyHost {
    fun onText(s: String) {}
    fun onDelete(word: Boolean) {}
    fun onSpace() {}
    fun onEnter() {}
    fun onCursor(dir: Int) {}
    fun onSwipe(path: List<Pair<Float, Float>>, centers: Map<Char, Pair<Float, Float>>, keyW: Float) {}
    fun onSuggestion(i: Int) {}
    fun onTool(id: String) {}
    fun onPaste(s: String) {}
}

enum class Panel { KEYS, EMOJI, CLIP, VOICE }

class KeyboardView(context: Context, private val prefs: Prefs, private val host: KeyHost) : View(context) {
    private class Key(val code: String, val label: String, val r: RectF)
    private enum class Mode { TAP, SWIPE, CURSOR, WORDDEL, ALT, DONE, SCROLL }
    private class Touch(val id: Int, val key: Key?, val x0: Float, val y0: Float) {
        var mode = Mode.TAP
        var x = x0; var y = y0; var anchor = x0
        val path = ArrayList<Pair<Float, Float>>()
        var longPress: Runnable? = null
        var repeat: Runnable? = null
    }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    var panel = Panel.KEYS
        set(v) { field = v; scroll = 0f; showTools = false; relayout() }
    var symbols = 0
        set(v) { field = v; relayout() }
    /** 0 — нет, 1 — одна буква, 2 — caps */
    var shift = 0
        set(v) { field = v; invalidate() }
    var lang = prefs.langs.first()
        set(v) { field = v; symbols = 0 }
    var suggestions: List<String> = emptyList()
        set(v) { field = v; showTools = false; invalidate() }
    var enterLabel = "⏎"
        set(v) { field = v; relayout() }
    var voiceStatus = ""
        set(v) { field = v; invalidate() }
    var voiceText = ""
        set(v) { field = v; invalidate() }
    var voiceLevel = 0f
    var listening = false
        set(v) { field = v; invalidate() }

    private var keys = listOf<Key>()
    private var showTools = false
    private var scroll = 0f
    private var maxScroll = 0f
    private var emojiTab = 1
    private var unit = 1f
    private var lastShiftTap = 0L
    private val touches = LinkedHashMap<Int, Touch>()
    private val press = HashMap<String, Float>()
    private val ripples = ArrayList<Triple<Float, Float, Long>>()
    private val trail = ArrayList<Triple<Float, Float, Long>>()
    private var altTouch: Touch? = null
    private var alts = listOf<String>()
    private var altIndex = 0
    private val altRect = RectF()
    private var lensStart = 0L
    private var lensKey: Key? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val blobPaints = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val theme get() = prefs.theme
    private val barH get() = dp(48f)
    private val keyH get() = dp(prefs.int("height", 52).toFloat())
    private val numberRow get() = prefs.bool("numbers", false)
    private val rowsCount get() = if (numberRow) 5 else 4
    private fun totalHeight() = (barH + keyH * rowsCount + dp(10f + prefs.int("bottom", 6))).toInt()

    fun reload() {
        if (lang !in prefs.langs) lang = prefs.langs.first()
        makeShaders(); requestLayout(); relayout()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), totalHeight())
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { makeShaders(); relayout() }

    private fun alpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    private fun makeShaders() {
        if (width == 0) return
        val light = Color.red(theme.text) < 128
        blobPaints.forEachIndexed { i, p ->
            p.shader = RadialGradient(0f, 0f, width * 0.45f, alpha(theme.blobs[i], 190), alpha(theme.blobs[i], 0), Shader.TileMode.CLAMP)
        }
        val a = prefs.int("glass", 30)
        glass.shader = LinearGradient(0f, 0f, 0f, keyH,
            alpha(theme.key, if (light) a + 140 else a + 22), alpha(theme.key, if (light) a + 90 else a - 10), Shader.TileMode.CLAMP)
        edge.shader = LinearGradient(0f, 0f, 0f, keyH, alpha(Color.WHITE, if (light) 240 else 130), alpha(Color.WHITE, 18), Shader.TileMode.CLAMP)
        edge.strokeWidth = dp(1f)
    }

    private fun relayout() {
        if (width == 0) return
        val w = width.toFloat()
        val list = ArrayList<Key>()
        val gap = dp(2.5f)
        fun key(code: String, label: String, x: Float, y: Float, kw: Float) {
            list += Key(code, label, RectF(x + gap, y + gap * 1.6f, x + kw - gap, y + keyH - gap * 0.8f))
        }
        var y = barH
        val lastY = barH + keyH * (rowsCount - 1)
        when (panel) {
            Panel.KEYS -> {
                if (numberRow) {
                    if (symbols == 0) "1234567890".forEachIndexed { i, c -> key(c.toString(), c.toString(), i * w / 10, y, w / 10) }
                    y += if (symbols == 0) keyH else 0f
                }
                val rows = when (symbols) { 0 -> LAYOUTS[lang]!!.rows; 1 -> SYMBOLS; else -> SYMBOLS2 }
                unit = w / maxOf(rows[0].length, rows[1].length)
                val h = if (numberRow && symbols != 0) keyH * 4 / 3 else keyH
                rows.forEachIndexed { r, s ->
                    var x = (w - s.length * unit) / 2
                    if (r == 2) {
                        val side = maxOf(x, unit * 1.2f)
                        val cu = (w - side * 2) / s.length
                        if (symbols == 0) key("SHIFT", "⇧", 0f, y, side) else key("PAGE", if (symbols == 1) "=\\<" else "?123", 0f, y, side)
                        key("DEL", "⌫", w - side, y, side)
                        x = side
                        s.forEach { c -> key(c.toString(), c.toString(), x, y, cu); x += cu }
                    } else s.forEach { c -> key(c.toString(), c.toString(), x, y, unit); x += unit }
                    y += h
                }
                val u = w / 10
                key("SYM", if (symbols == 0) "?123" else "АБВ", 0f, lastY, u * 1.4f)
                key("LANG", "🌐", u * 1.4f, lastY, u)
                key(",", ",", u * 2.4f, lastY, u)
                key("SPACE", LAYOUTS[lang]!!.label, u * 3.4f, lastY, u * 4.1f)
                key(".", ".", u * 7.5f, lastY, u)
                key("ENTER", enterLabel, u * 8.5f, lastY, u * 1.5f)
            }
            else -> {
                key("ABC", "АБВ", 0f, lastY, w * 0.22f)
                if (panel == Panel.EMOJI) key("SPACE", "пробел", w * 0.22f, lastY, w * 0.56f)
                if (panel == Panel.VOICE && prefs.bool("ai", false)) key("AI", "✦ Улучшить", w * 0.22f, lastY, w * 0.56f)
                key("DEL", "⌫", w * 0.78f, lastY, w * 0.22f)
            }
        }
        keys = list
        invalidate()
    }

    // ---------- отрисовка ----------

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(alpha(theme.bg, prefs.int("opacity", 88) * 255 / 100))
        val anim = prefs.bool("animate", true)
        val t = if (anim) now / 4200.0 else 1.0
        blobPaints.forEachIndexed { i, p ->
            c.save()
            c.translate((w * (0.18 + 0.32 * i + 0.16 * sin(t + i * 2.1))).toFloat(), (h * (0.5 + 0.34 * cos(t * 0.8 + i * 1.7))).toFloat())
            c.drawCircle(0f, 0f, w * 0.45f, p)
            c.restore()
        }
        drawBar(c)
        when (panel) {
            Panel.EMOJI -> drawEmoji(c)
            Panel.CLIP -> drawClips(c)
            Panel.VOICE -> drawVoice(c, now)
            Panel.KEYS -> {}
        }
        var busy = false
        for (k in keys) {
            var p = press[k.code] ?: 0f
            if (touches.values.any { it.key?.code == k.code && it.mode != Mode.DONE }) p = 1f
            else if (p > 0f) { p = (p - 0.09f).coerceAtLeast(0f); busy = true }
            press[k.code] = p
            drawKey(c, k, p)
        }
        val ri = ripples.iterator()
        while (ri.hasNext()) {
            val (x, y, t0) = ri.next()
            val f = (now - t0) / 420f
            if (f >= 1f) { ri.remove(); continue }
            stroke.color = alpha(prefs.accent, ((1 - f) * 120).toInt()); stroke.strokeWidth = dp(2f)
            c.drawCircle(x, y, dp(10f) + f * dp(46f), stroke)
            busy = true
        }
        trail.removeAll { now - it.third > 260 }
        for (i in 1 until trail.size) {
            val a = trail[i - 1]; val b = trail[i]
            val life = 1f - (now - b.third) / 260f
            stroke.color = alpha(prefs.accent, (life * 230).toInt()); stroke.strokeWidth = dp(2f) + life * dp(8f)
            c.drawLine(a.first, a.second, b.first, b.second, stroke)
            busy = true
        }
        if (altTouch != null) drawAlts(c) else lensKey?.let { if (prefs.bool("popup", true)) drawLens(c, it, now) }
        if (busy || listening) postInvalidateOnAnimation() else if (anim && isShown) postInvalidateDelayed(40)
    }

    private fun glassRect(c: Canvas, r: RectF, radius: Float) {
        c.save()
        c.translate(r.left, r.top)
        val local = RectF(0f, 0f, r.width(), r.height())
        c.drawRoundRect(local, radius, radius, glass)
        c.drawRoundRect(local, radius, radius, edge)
        c.restore()
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = theme.text) {
        text.textSize = size; text.color = color
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun drawKey(c: Canvas, k: Key, p: Float) {
        val radius = dp(prefs.int("radius", 13).toFloat())
        c.save()
        c.scale(1 - 0.07f * p, 1 - 0.07f * p, k.r.centerX(), k.r.centerY())
        glassRect(c, k.r, radius)
        val accent = k.code == "ENTER" || (k.code == "SHIFT" && shift > 0)
        if (accent) { fill.color = alpha(prefs.accent, 205); c.drawRoundRect(k.r, radius, radius, fill) }
        if (p > 0) { fill.color = alpha(prefs.accent, (110 * p).toInt()); c.drawRoundRect(k.r, radius, radius, fill) }
        var s = k.label
        var size = dp(22f)
        if (k.code.length == 1 && shift > 0 && symbols == 0) s = s.uppercase()
        if (k.code == "SHIFT" && shift == 2) s = "⇪"
        if (k.code.length > 1) size = dp(if (k.code == "SPACE" || k.code == "SYM" || k.code == "AI" || k.code == "ABC") 13f else 20f)
        label(c, s, k.r.centerX(), k.r.centerY(), size, if (k.code == "SPACE") alpha(theme.text, 150) else theme.text)
        c.restore()
    }

    private fun drawLens(c: Canvas, k: Key, now: Long) {
        val f = ((now - lensStart) / 120f).coerceAtMost(1f)
        val ease = 1f + 0.12f * sin(f * PI).toFloat()
        val w = k.r.width() * (1f + 0.6f * f) * ease; val h = k.r.height() * (1f + 0.15f * f)
        val cx = k.r.centerX().coerceIn(w / 2, width - w / 2)
        val bottom = k.r.top - dp(4f) * f
        val r = RectF(cx - w / 2, (bottom - h).coerceAtLeast(0f), cx + w / 2, bottom.coerceAtLeast(h))
        fill.color = alpha(theme.bg, 235); c.drawRoundRect(r, dp(18f), dp(18f), fill)
        fill.color = alpha(prefs.accent, 90); c.drawRoundRect(r, dp(18f), dp(18f), fill)
        glassRect(c, r, dp(18f))
        label(c, if (shift > 0 && symbols == 0) k.label.uppercase() else k.label, r.centerX(), r.centerY(), dp(30f))
        if (f < 1f) postInvalidateOnAnimation()
    }

    private fun drawAlts(c: Canvas) {
        fill.color = alpha(theme.bg, 245); c.drawRoundRect(altRect, dp(16f), dp(16f), fill)
        glassRect(c, altRect, dp(16f))
        val cw = altRect.width() / alts.size
        alts.forEachIndexed { i, s ->
            val x = altRect.left + cw * i
            if (i == altIndex) { fill.color = prefs.accent; c.drawRoundRect(x + dp(3f), altRect.top + dp(3f), x + cw - dp(3f), altRect.bottom - dp(3f), dp(12f), dp(12f), fill) }
            label(c, if (shift > 0) s.uppercase() else s, x + cw / 2, altRect.centerY(), dp(22f))
        }
    }

    private fun toolIds() = listOfNotNull("settings", "clip", "emoji", if (prefs.bool("ai", false)) "ai" else null, "fix")

    private fun drawBar(c: Canvas) {
        val mid = barH / 2 + dp(2f)
        when (panel) {
            Panel.EMOJI -> {
                val tabs = listOf("🕘") + EMOJI.keys
                val tw = width.toFloat() / tabs.size
                tabs.forEachIndexed { i, s ->
                    if (i == emojiTab) { fill.color = alpha(prefs.accent, 140); c.drawCircle(tw * i + tw / 2, mid, dp(18f), fill) }
                    label(c, s, tw * i + tw / 2, mid, dp(19f))
                }
                return
            }
            Panel.CLIP -> { label(c, "Буфер обмена  •  удерживай, чтобы удалить", width / 2f, mid, dp(13f)); return }
            Panel.VOICE -> { label(c, voiceStatus, width / 2f, mid, dp(14f)); return }
            Panel.KEYS -> {}
        }
        val side = dp(46f)
        val pill = RectF(dp(5f), dp(6f), width - dp(5f), barH - dp(1f))
        glassRect(c, pill, dp(22f))
        // микрофон
        val mx = width - side / 2 - dp(5f)
        fill.color = prefs.accent; c.drawCircle(mx, mid, dp(17f), fill)
        drawMic(c, mx, mid, 1f, Color.WHITE)
        label(c, if (showTools || suggestions.isEmpty()) "✦" else "⋯", side / 2 + dp(5f), mid, dp(18f), prefs.accent)
        val left = side + dp(5f); val right = width - side - dp(5f)
        if (showTools || suggestions.isEmpty()) {
            val ids = toolIds()
            val cw = (right - left) / ids.size
            ids.forEachIndexed { i, id ->
                val s = when (id) { "settings" -> "⚙"; "clip" -> "📋"; "emoji" -> "☺"; "ai" -> "AI"; else -> "Aя" }
                label(c, s, left + cw * i + cw / 2, mid, dp(if (id == "ai" || id == "fix") 15f else 20f))
            }
        } else {
            val cw = (right - left) / 3
            // лучший вариант — в центре
            val order = listOf(1, 0, 2)
            suggestions.take(3).forEachIndexed { i, s ->
                val x = left + cw * order[i] + cw / 2
                if (i == 0) { fill.color = alpha(prefs.accent, 70); c.drawRoundRect(x - cw / 2 + dp(3f), dp(10f), x + cw / 2 - dp(3f), barH - dp(5f), dp(16f), dp(16f), fill) }
                text.textSize = dp(16f)
                var shown = s
                while (shown.length > 3 && text.measureText(shown) > cw - dp(12f)) shown = shown.dropLast(2) + "…"
                label(c, shown, x, mid, dp(16f))
            }
        }
    }

    private fun drawMic(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        fill.color = color
        c.drawRoundRect(x - dp(3.5f) * s, y - dp(9f) * s, x + dp(3.5f) * s, y + dp(2f) * s, dp(4f) * s, dp(4f) * s, fill)
        stroke.color = color; stroke.strokeWidth = dp(1.8f) * s
        c.drawArc(x - dp(7f) * s, y - dp(7f) * s, x + dp(7f) * s, y + dp(6f) * s, 0f, 180f, false, stroke)
        c.drawLine(x, y + dp(6f) * s, x, y + dp(10f) * s, stroke)
    }

    private val gridTop get() = barH + dp(4f)
    private val gridBottom get() = barH + keyH * (rowsCount - 1)

    private fun emojiList() = if (emojiTab == 0) prefs.list("recent") else EMOJI.values.toList()[emojiTab - 1]

    private fun drawEmoji(c: Canvas) {
        val list = emojiList()
        val cell = width / 8f
        maxScroll = (ceil(list.size / 8f) * cell - (gridBottom - gridTop)).coerceAtLeast(0f)
        c.save(); c.clipRect(0f, gridTop, width.toFloat(), gridBottom)
        list.forEachIndexed { i, e ->
            val y = gridTop + (i / 8) * cell - scroll
            if (y + cell > gridTop && y < gridBottom) label(c, e, (i % 8) * cell + cell / 2, y + cell / 2, dp(27f))
        }
        c.restore()
    }

    private fun drawClips(c: Canvas) {
        val pinned = prefs.list("pinned")
        val list = pinned + prefs.list("clips").filter { it !in pinned }
        val rh = dp(50f)
        maxScroll = (list.size * rh - (gridBottom - gridTop)).coerceAtLeast(0f)
        if (list.isEmpty()) label(c, "Пока пусто — скопируй что-нибудь", width / 2f, (gridTop + gridBottom) / 2, dp(14f))
        c.save(); c.clipRect(0f, gridTop, width.toFloat(), gridBottom)
        list.forEachIndexed { i, s ->
            val y = gridTop + i * rh - scroll
            val r = RectF(dp(8f), y + dp(3f), width - dp(8f), y + rh - dp(3f))
            glassRect(c, r, dp(14f))
            val one = s.replace('\n', ' ')
            text.textSize = dp(14f); text.textAlign = Paint.Align.LEFT; text.color = theme.text
            val n = text.breakText(one, true, r.width() - dp(64f), null)
            c.drawText(if (n < one.length) one.take(n) + "…" else one, r.left + dp(14f), r.centerY() + dp(5f), text)
            text.textAlign = Paint.Align.CENTER
            label(c, if (s in pinned) "★" else "☆", r.right - dp(24f), r.centerY(), dp(20f), prefs.accent)
        }
        c.restore()
    }

    private fun drawVoice(c: Canvas, now: Long) {
        val cx = width / 2f; val cy = (gridTop + gridBottom) / 2 - dp(14f)
        val lvl = if (listening) voiceLevel else 0f
        for (i in 3 downTo 1) {
            val pulse = if (listening) sin(now / 260.0 - i).toFloat() * dp(3f) else 0f
            fill.color = alpha(prefs.accent, 70 - i * 15)
            c.drawCircle(cx, cy, dp(34f) + i * (dp(9f) + lvl * dp(14f)) + pulse, fill)
        }
        fill.color = if (listening) prefs.accent else alpha(prefs.accent, 140)
        c.drawCircle(cx, cy, dp(34f), fill)
        drawMic(c, cx, cy, 2f, Color.WHITE)
        label(c, voiceText.takeLast(46), cx, gridBottom - dp(14f), dp(15f))
    }

    // ---------- касания ----------

    private fun feedback(code: String) {
        val ms = prefs.int("vibro", 12)
        if (ms > 0) vib.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        val vol = prefs.int("sound", 0)
        if (vol > 0) audio.playSoundEffect(when (code) {
            "DEL" -> AudioManager.FX_KEYPRESS_DELETE
            "SPACE" -> AudioManager.FX_KEYPRESS_SPACEBAR
            "ENTER" -> AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }, vol / 100f)
    }

    /** ближайшая клавиша — нет «мёртвых зон» между кнопками */
    private fun keyAt(x: Float, y: Float): Key? {
        if (y < barH) return null
        if (panel != Panel.KEYS && y < gridBottom) return null
        return keys.minByOrNull { k ->
            val dx = maxOf(k.r.left - x, 0f, x - k.r.right); val dy = maxOf(k.r.top - y, 0f, y - k.r.bottom)
            dx * dx + dy * dy
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                val t = touches[e.getPointerId(p)] ?: continue
                for (h in 0 until e.historySize) move(t, e.getHistoricalX(p, h), e.getHistoricalY(p, h))
                move(t, e.getX(p), e.getY(p))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(e.getPointerId(i))
            MotionEvent.ACTION_CANCEL -> { touches.values.forEach(::stop); touches.clear(); altTouch = null; lensKey = null }
        }
        invalidate()
        return true
    }

    private fun stop(t: Touch) {
        t.longPress?.let(::removeCallbacks); t.repeat?.let(::removeCallbacks)
    }

    private fun down(id: Int, x: Float, y: Float) {
        // быстрый набор двумя пальцами: предыдущая буква печатается сразу
        touches.values.filter { it.mode == Mode.TAP && it.key != null && it.key.code != "DEL" }.forEach {
            stop(it); fire(it.key!!); it.mode = Mode.DONE
        }
        val k = keyAt(x, y)
        val t = Touch(id, k, x, y)
        touches[id] = t
        if (k != null) {
            feedback(k.code)
            if (prefs.bool("ripple", true)) ripples += Triple(x, y, SystemClock.uptimeMillis())
            if (k.code.length == 1) { lensKey = k; lensStart = SystemClock.uptimeMillis() }
            if (k.code == "DEL") {
                host.onDelete(false)
                t.repeat = object : Runnable { override fun run() { host.onDelete(false); postDelayed(this, 55) } }.also { postDelayed(it, 420) }
                return
            }
        }
        t.longPress = Runnable { longPress(t) }.also { postDelayed(it, prefs.int("longpress", 320).toLong()) }
    }

    private fun longPress(t: Touch) {
        if (t.mode != Mode.TAP) return
        if (panel == Panel.CLIP && t.key == null) {
            clipAt(t.y)?.let { s ->
                prefs.saveList("clips", prefs.list("clips") - s); prefs.saveList("pinned", prefs.list("pinned") - s)
                t.mode = Mode.DONE; invalidate()
            }
            return
        }
        val k = t.key ?: return
        if (k.code == "LANG") { t.mode = Mode.DONE; host.onTool("picker"); return }
        if (k.code == ",") { t.mode = Mode.DONE; host.onTool("settings"); return }
        if (k.code.length != 1) return
        val list = ArrayList<String>()
        if (symbols == 0 && !numberRow) {
            val idx = LAYOUTS[lang]!!.rows[0].indexOf(k.code)
            if (idx in 0..9) list += ((idx + 1) % 10).toString()
        }
        ALTS[k.code]?.forEach { list += it.toString() }
        if (list.isEmpty()) return
        alts = list; altTouch = t; t.mode = Mode.ALT; lensKey = null
        // буквенный вариант (ё, ъ) выбран по умолчанию
        altIndex = if (list.size > 1 && list[0][0].isDigit() && list[1][0].isLetter()) 1 else 0
        val cw = dp(44f); val w = cw * list.size
        val left = (k.r.centerX() - cw * (altIndex + 0.5f)).coerceIn(0f, maxOf(0f, width - w))
        altRect.set(left, maxOf(0f, k.r.top - dp(58f)), left + w, maxOf(dp(52f), k.r.top - dp(6f)))
        t.anchor = t.x - (altRect.left + cw * (altIndex + 0.5f))
        feedback("ALT"); invalidate()
    }

    private fun move(t: Touch, x: Float, y: Float) {
        t.x = x
        val dy = y - t.y; t.y = y
        val k = t.key
        when (t.mode) {
            Mode.ALT -> altIndex = ((x - t.anchor - altRect.left) / (altRect.width() / alts.size)).toInt().coerceIn(0, alts.size - 1)
            Mode.SWIPE -> addSwipePoint(t, x, y)
            Mode.CURSOR -> while (abs(x - t.anchor) > dp(11f)) {
                val dir = if (x > t.anchor) 1 else -1
                host.onCursor(dir); t.anchor += dir * dp(11f)
            }
            Mode.WORDDEL -> while (t.anchor - x > dp(42f)) { host.onDelete(true); feedback("DEL"); t.anchor -= dp(42f) }
            Mode.SCROLL -> scroll = (scroll - dy).coerceIn(0f, maxScroll)
            Mode.TAP -> {
                if (k == null) {
                    if (panel != Panel.KEYS && abs(y - t.y0) > dp(8f)) { t.mode = Mode.SCROLL; stop(t) }
                } else if (k.code == "SPACE" && abs(x - t.x0) > dp(18f)) { stop(t); t.mode = Mode.CURSOR; t.anchor = x }
                else if (k.code == "DEL" && t.x0 - x > dp(36f)) { stop(t); t.mode = Mode.WORDDEL; t.anchor = x + dp(42f) }
                else if (k.code.length == 1 && k.code[0].isLetter() && symbols == 0 && touches.size == 1 &&
                    prefs.bool("swipe", true) && hypot(x - t.x0, y - t.y0) > unit * 0.85f) {
                    stop(t); t.mode = Mode.SWIPE; lensKey = null
                    addSwipePoint(t, t.x0, t.y0); addSwipePoint(t, x, y)
                }
            }
            Mode.DONE -> {}
        }
    }

    private fun addSwipePoint(t: Touch, x: Float, y: Float) {
        t.path += x to y
        trail += Triple(x, y, SystemClock.uptimeMillis())
    }

    private fun up(id: Int) {
        val t = touches.remove(id) ?: return
        stop(t)
        lensKey = null
        when (t.mode) {
            Mode.ALT -> {
                val s = alts[altIndex]
                host.onText(if (shift > 0) s.uppercase() else s)
                if (shift == 1) shift = 0
                altTouch = null
            }
            Mode.SWIPE -> {
                val centers = keys.filter { it.code.length == 1 && it.code[0].isLetter() }.associate { it.code[0] to (it.r.centerX() to it.r.centerY()) }
                host.onSwipe(t.path, centers, unit)
            }
            Mode.TAP -> if (t.key != null) { if (t.key.code != "DEL") fire(t.key) } else tapArea(t.x, t.y)
            else -> {}
        }
    }

    private fun fire(k: Key) {
        when (k.code) {
            "SHIFT" -> {
                val now = SystemClock.uptimeMillis()
                shift = if (now - lastShiftTap < 300) 2 else if (shift == 0) 1 else 0
                lastShiftTap = now
            }
            "SYM" -> symbols = if (symbols == 0) 1 else 0
            "PAGE" -> symbols = if (symbols == 1) 2 else 1
            "LANG" -> host.onTool("lang")
            "SPACE" -> host.onSpace()
            "ENTER" -> host.onEnter()
            "ABC" -> { host.onTool("abc"); panel = Panel.KEYS }
            "AI" -> host.onTool("ai")
            "DEL" -> {}
            else -> {
                host.onText(if (shift > 0 && symbols == 0) k.code.uppercase() else k.code)
                if (shift == 1) shift = 0
            }
        }
    }

    private fun clipAt(y: Float): String? {
        if (y < gridTop || y > gridBottom) return null
        val pinned = prefs.list("pinned")
        return (pinned + prefs.list("clips").filter { it !in pinned }).getOrNull(((y - gridTop + scroll) / dp(50f)).toInt())
    }

    private fun tapArea(x: Float, y: Float) {
        if (y < barH) { tapBar(x); return }
        if (y > gridBottom) return
        when (panel) {
            Panel.EMOJI -> {
                val cell = width / 8f
                val e = emojiList().getOrNull(((y - gridTop + scroll) / cell).toInt() * 8 + (x / cell).toInt()) ?: return
                feedback("EMOJI")
                host.onPaste(e)
                prefs.saveList("recent", (listOf(e) + prefs.list("recent").filter { it != e }).take(32))
            }
            Panel.CLIP -> {
                val s = clipAt(y) ?: return
                feedback("CLIP")
                if (x > width - dp(56f)) {
                    val p = prefs.list("pinned")
                    prefs.saveList("pinned", if (s in p) p - s else p + s)
                } else host.onPaste(s)
            }
            Panel.VOICE -> host.onTool("mic")
            Panel.KEYS -> {}
        }
    }

    private fun tapBar(x: Float) {
        if (panel == Panel.EMOJI) { emojiTab = (x / (width.toFloat() / (EMOJI.size + 1))).toInt().coerceIn(0, EMOJI.size); scroll = 0f; return }
        if (panel != Panel.KEYS) return
        val side = dp(46f) + dp(5f)
        feedback("BAR")
        when {
            x > width - side -> host.onTool("voice")
            x < side -> if (suggestions.isNotEmpty()) showTools = !showTools
            showTools || suggestions.isEmpty() -> {
                val ids = toolIds()
                host.onTool(ids[((x - side) / ((width - side * 2) / ids.size)).toInt().coerceIn(0, ids.size - 1)])
                showTools = false
            }
            else -> {
                val slot = ((x - side) / ((width - side * 2) / 3)).toInt().coerceIn(0, 2)
                val idx = listOf(1, 0, 2)[slot]
                if (idx < suggestions.size) host.onSuggestion(idx)
            }
        }
    }

    override fun onDetachedFromWindow() {
        touches.values.forEach(::stop); touches.clear(); altTouch = null; lensKey = null
        super.onDetachedFromWindow()
    }
}
