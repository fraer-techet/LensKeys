package com.p1dor.lenskeys

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Build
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
        set(v) { field = v; scroll = 0f; showTools = false; lensAlpha = 0f; relayout() }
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
        set(v) { field = v; invalidate() }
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
    private val trail = ArrayList<Triple<Float, Float, Long>>()
    private var altTouch: Touch? = null
    private var alts = listOf<String>()
    private var altIndex = 0
    private val altRect = RectF()
    private var lensStart = 0L
    private var lensKey: Key? = null

    // жидкая капля
    private var lx = 0f
    private var ly = 0f
    private var vx = 0f
    private var vy = 0f
    private var srcX = 0f
    private var srcY = 0f
    private var lensAlpha = 0f
    private var lensSeen = 0L
    private var lastFrame = 0L
    private val lensBox = RectF()

    private val gl = Glass.create()
    private var params = GlassParams(prefs, d)
    private var sharp: Bitmap? = null
    private var soft: Bitmap? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101014.toInt(); setShadowLayer(dp(5f), 0f, dp(2f), 0x40000000) }
    private val frosted = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val icons = HashMap<Int, Drawable>()
    private val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val light get() = prefs.style.light
    private val ink get() = if (light) 0xFF15171C.toInt() else Color.WHITE
    private val barH get() = dp(50f)
    private val keyH get() = dp(prefs.int("height", 52).toFloat())
    private val numberRow get() = prefs.bool("numbers", false)
    private val rowsCount get() = if (numberRow) 5 else 4
    private fun totalHeight() = (barH + keyH * rowsCount + dp(10f + prefs.int("bottom", 6))).toInt()

    fun reload() {
        if (lang !in prefs.langs) lang = prefs.langs.first()
        params = GlassParams(prefs, d)
        makeBackdrop(); requestLayout(); relayout()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), totalHeight())
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { makeBackdrop(); relayout() }

    private fun alpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    private var backdropKey = ""
    private fun makeBackdrop() {
        if (width == 0 || height == 0) return
        val id = "$width/$height/${prefs.int("theme", 0)}/${prefs.int("dim", 25)}/${prefs.int("bg", 0)}"
        if (id == backdropKey) return
        backdropKey = id
        val (a, b) = Backdrop.make(context, prefs.style, width, height, prefs.int("dim", 25))
        sharp = a; soft = b
        frosted.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        if (Build.VERSION.SDK_INT >= 33) gl?.backdrop(a, b)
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
        val dt = ((now - lastFrame) / 1000f).coerceIn(0.001f, 0.032f)
        lastFrame = now
        var busy = animateKeys(dt)
        busy = animateLens(now, dt) || busy
        trail.removeAll { now - it.third > 240 }
        if (trail.isNotEmpty()) busy = true

        val glass = gl
        if (Build.VERSION.SDK_INT >= 33 && glass != null && c.isHardwareAccelerated) {
            glass.scene(c, width, height) { drawScene(it, now) }
            if (lensAlpha > 0.01f) {
                stroke.color = alpha(Color.BLACK, (45 * lensAlpha).toInt()); stroke.strokeWidth = dp(3f)
                c.drawRoundRect(lensBox, lensBox.height() / 2, lensBox.height() / 2, stroke)
                glass.drop(c, lensBox, srcX, srcY, params, lensAlpha)
            }
        } else {
            drawScene(c, now)
            val k = lensKey
            if (k != null && prefs.bool("popup", true)) {
                surface(c, lensBox, lensBox.height() / 2, 0f, alpha(prefs.accent, 110))
                label(c, shown(k), lensBox.centerX(), lensBox.centerY(), dp(30f))
            }
        }
        if (altTouch != null) drawAlts(c)
        if (busy || listening) postInvalidateOnAnimation()
    }

    private fun animateKeys(dt: Float): Boolean {
        var busy = false
        for (k in keys) {
            val held = touches.values.any { it.key?.code == k.code && it.mode != Mode.DONE }
            var p = press[k.code] ?: 0f
            val target = if (held) 1f else 0f
            p += (target - p) * (dt * if (held) 28f else 11f).coerceAtMost(1f)
            if (abs(target - p) < 0.01f) p = target else busy = true
            press[k.code] = p
        }
        return busy
    }

    /** пружина: капля перетекает между клавишами и растягивается по скорости */
    private fun animateLens(now: Long, dt: Float): Boolean {
        val w = maxOf(unit * 1.45f, dp(52f)) * params.lensSize
        val h = keyH * 1.08f * params.lensSize
        var tx = lx; var ty = ly; var on = false
        val moving = touches.values.lastOrNull { it.mode == Mode.SWIPE || it.mode == Mode.CURSOR }
        val k = lensKey
        if (moving != null && altTouch == null) {
            val space = keys.firstOrNull { it.code == "SPACE" }
            srcX = moving.x
            srcY = if (moving.mode == Mode.CURSOR && space != null) space.r.centerY() else moving.y
            tx = moving.x; ty = srcY - keyH; on = true
        } else if (k != null && altTouch == null && prefs.bool("popup", true)) {
            srcX = k.r.centerX(); srcY = k.r.centerY()
            tx = srcX; ty = k.r.top - h / 2 - dp(3f); on = true
        }
        tx = tx.coerceIn(w / 2, maxOf(w / 2, width - w / 2))
        ty = ty.coerceAtLeast(h / 2)
        if (on) {
            if (lensAlpha < 0.05f) { lx = tx; ly = ty + keyH * 0.45f; vx = 0f; vy = 0f }
            lensSeen = now
        }
        val goal = if (on || now - lensSeen < 110) 1f else 0f
        lensAlpha += (goal - lensAlpha) * (dt * if (goal > 0) 26f else 14f).coerceAtMost(1f)
        if (lensAlpha < 0.01f && goal == 0f) { lensAlpha = 0f; return false }
        if (!on) { tx = lx; ty = ly }
        vx += ((tx - lx) * 620f - vx * 34f) * dt
        vy += ((ty - ly) * 620f - vy * 34f) * dt
        lx += vx * dt; ly += vy * dt
        val stretch = (abs(vx) / (width * 6f)).coerceAtMost(0.34f)
        val tall = (abs(vy) / (width * 6f)).coerceAtMost(0.22f)
        val grow = 0.7f + 0.3f * lensAlpha
        val sw = w * grow * (1 + stretch - tall * 0.5f)
        val sh = h * grow * (1 + tall - stretch * 0.45f)
        lensBox.set(lx - sw / 2, ly - sh / 2, lx + sw / 2, ly + sh / 2)
        return abs(vx) + abs(vy) > 2f || abs(goal - lensAlpha) > 0.01f || (!on && goal > 0f)
    }

    private fun baseTint(): Int {
        val a = (params.tint * 255).toInt()
        return if (light) alpha(Color.WHITE, a + 90) else alpha(Color.WHITE, a)
    }

    /** стеклянная поверхность: шейдер, а на старых Android — матовая имитация */
    private fun surface(c: Canvas, r: RectF, radius: Float, pressed: Float, tint: Int = baseTint()) {
        val glass = gl
        c.drawRoundRect(r, radius, radius, shadow)
        if (Build.VERSION.SDK_INT >= 33 && glass != null && c.isHardwareAccelerated) glass.key(c, r, radius, params, tint, pressed)
        else {
            c.drawRoundRect(r, radius, radius, frosted)
            fill.color = tint; c.drawRoundRect(r, radius, radius, fill)
            stroke.color = alpha(Color.WHITE, 60); stroke.strokeWidth = dp(1f); c.drawRoundRect(r, radius, radius, stroke)
        }
    }

    private fun drawScene(c: Canvas, now: Long) {
        sharp?.let { c.drawBitmap(it, 0f, 0f, null) }
        drawBar(c)
        when (panel) {
            Panel.EMOJI -> drawEmoji(c)
            Panel.CLIP -> drawClips(c)
            Panel.VOICE -> drawVoice(c, now)
            Panel.KEYS -> {}
        }
        for (k in keys) drawKey(c, k, press[k.code] ?: 0f)
        for (i in 1 until trail.size) {
            val a = trail[i - 1]; val b = trail[i]
            val life = (1f - (now - b.third) / 240f).coerceAtLeast(0f)
            stroke.color = alpha(prefs.accent, (life * 220).toInt()); stroke.strokeWidth = dp(2f) + life * dp(7f)
            c.drawLine(a.first, a.second, b.first, b.second, stroke)
        }
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = ink) {
        text.textSize = size; text.color = color
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun icon(c: Canvas, res: Int, x: Float, y: Float, size: Float = 22f, color: Int = ink) {
        val i = icons.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        val h = dp(size) / 2
        i.setTint(color)
        i.setBounds((x - h).toInt(), (y - h).toInt(), (x + h).toInt(), (y + h).toInt())
        i.draw(c)
    }

    private fun shown(k: Key) = if (shift > 0 && symbols == 0) k.label.uppercase() else k.label

    private fun drawKey(c: Canvas, k: Key, p: Float) {
        val radius = dp(prefs.int("radius", 14).toFloat())
        c.save()
        val scale = 1f + 0.07f * p
        c.scale(scale, scale, k.r.centerX(), k.r.centerY())
        val accent = k.code == "ENTER" || (k.code == "SHIFT" && shift > 0)
        surface(c, k.r, radius, p, if (accent) alpha(prefs.accent, 205) else baseTint())
        val x = k.r.centerX(); val y = k.r.centerY()
        val on = if (accent) Color.WHITE else ink
        when (k.code) {
            "SHIFT" -> icon(c, when (shift) { 0 -> R.drawable.ic_shift; 1 -> R.drawable.ic_shift_fill; else -> R.drawable.ic_caps }, x, y, 23f, on)
            "DEL" -> icon(c, R.drawable.ic_backspace, x, y, 24f)
            "LANG" -> icon(c, R.drawable.ic_globe, x, y, 21f)
            "ENTER" -> icon(c, when (enterLabel) {
                "🔍" -> R.drawable.ic_search; "➤" -> R.drawable.ic_send; "→" -> R.drawable.ic_arrow_right; else -> R.drawable.ic_enter
            }, x, y, 22f, on)
            "SPACE" -> label(c, k.label, x, y, dp(13f), alpha(ink, 150))
            "SYM", "ABC", "AI", "PAGE" -> label(c, if (k.code == "AI") "Улучшить" else k.label, x, y, dp(14f))
            else -> label(c, shown(k), x, y, dp(23f))
        }
        c.restore()
    }

    private fun drawAlts(c: Canvas) {
        surface(c, altRect, altRect.height() / 2, 0f, alpha(if (light) Color.WHITE else 0xFF20222A.toInt(), 225))
        val cw = altRect.width() / alts.size
        alts.forEachIndexed { i, s ->
            val x = altRect.left + cw * i
            if (i == altIndex) { fill.color = prefs.accent; c.drawCircle(x + cw / 2, altRect.centerY(), minOf(cw, altRect.height()) / 2 - dp(4f), fill) }
            label(c, if (shift > 0) s.uppercase() else s, x + cw / 2, altRect.centerY(), dp(22f), if (i == altIndex) Color.WHITE else ink)
        }
    }

    private fun toolIds() = listOfNotNull("settings", "clip", "emoji", if (prefs.bool("ai", false)) "ai" else null, "fix")

    private fun drawBar(c: Canvas) {
        val mid = barH / 2 + dp(2f)
        val pill = RectF(dp(6f), dp(7f), width - dp(6f), barH - dp(2f))
        surface(c, pill, pill.height() / 2, 0f)
        when (panel) {
            Panel.EMOJI -> {
                val tabs = listOf(R.drawable.ic_clock, R.drawable.ic_smile, R.drawable.ic_hand, R.drawable.ic_heart,
                    R.drawable.ic_paw, R.drawable.ic_coffee, R.drawable.ic_ball)
                val tw = width.toFloat() / tabs.size
                tabs.forEachIndexed { i, res ->
                    if (i == emojiTab) { fill.color = alpha(prefs.accent, 200); c.drawCircle(tw * i + tw / 2, mid, dp(17f), fill) }
                    icon(c, res, tw * i + tw / 2, mid, 20f, if (i == emojiTab) Color.WHITE else ink)
                }
                return
            }
            Panel.CLIP -> { label(c, "Буфер обмена · удерживай, чтобы удалить", width / 2f, mid, dp(13f)); return }
            Panel.VOICE -> { label(c, voiceStatus, width / 2f, mid, dp(13f)); return }
            Panel.KEYS -> {}
        }
        val side = dp(46f)
        val mx = width - side / 2 - dp(6f)
        fill.color = prefs.accent; c.drawCircle(mx, mid, dp(17f), fill)
        icon(c, R.drawable.ic_mic, mx, mid, 19f, Color.WHITE)
        val tools = showTools || suggestions.isEmpty()
        icon(c, if (showTools) R.drawable.ic_chevron_left else R.drawable.ic_grid, side / 2 + dp(6f), mid, 19f, alpha(ink, 170))
        val left = side + dp(5f); val right = width - side - dp(5f)
        if (tools) {
            val ids = toolIds()
            val cw = (right - left) / ids.size
            ids.forEachIndexed { i, id ->
                icon(c, when (id) {
                    "settings" -> R.drawable.ic_sliders; "clip" -> R.drawable.ic_clipboard; "emoji" -> R.drawable.ic_smile
                    "ai" -> R.drawable.ic_sparkles; else -> R.drawable.ic_swap
                }, left + cw * i + cw / 2, mid, 21f)
            }
        } else {
            val cw = (right - left) / 3
            val order = listOf(1, 0, 2)
            suggestions.take(3).forEachIndexed { i, s ->
                val x = left + cw * order[i] + cw / 2
                if (i == 0) surface(c, RectF(x - cw / 2 + dp(2f), dp(11f), x + cw / 2 - dp(2f), barH - dp(6f)), dp(18f), 0f, alpha(prefs.accent, 90))
                text.textSize = dp(16f)
                var word = s
                while (word.length > 3 && text.measureText(word) > cw - dp(12f)) word = word.dropLast(2) + "…"
                label(c, word, x, mid, dp(16f))
            }
        }
    }

    private val gridTop get() = barH + dp(4f)
    private val gridBottom get() = barH + keyH * (rowsCount - 1)

    private fun emojiList() = if (emojiTab == 0) prefs.list("recent") else EMOJI.values.toList()[emojiTab - 1]

    private fun drawEmoji(c: Canvas) {
        val list = emojiList()
        val cell = width / 8f
        maxScroll = (ceil(list.size / 8f) * cell - (gridBottom - gridTop)).coerceAtLeast(0f)
        c.save(); c.clipRect(0f, gridTop, width.toFloat(), gridBottom)
        surface(c, RectF(dp(6f), gridTop, width - dp(6f), gridBottom - dp(2f)), dp(20f), 0f)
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
            if (y + rh < gridTop || y > gridBottom) return@forEachIndexed
            val r = RectF(dp(8f), y + dp(3f), width - dp(8f), y + rh - dp(3f))
            surface(c, r, dp(16f), 0f)
            val one = s.replace('\n', ' ')
            text.textSize = dp(14f); text.textAlign = Paint.Align.LEFT; text.color = ink
            val n = text.breakText(one, true, r.width() - dp(64f), null)
            c.drawText(if (n < one.length) one.take(n) + "…" else one, r.left + dp(14f), r.centerY() + dp(5f), text)
            text.textAlign = Paint.Align.CENTER
            icon(c, if (s in pinned) R.drawable.ic_star_fill else R.drawable.ic_star, r.right - dp(24f), r.centerY(), 19f, prefs.accent)
        }
        c.restore()
    }

    private fun drawVoice(c: Canvas, now: Long) {
        val cx = width / 2f; val cy = (gridTop + gridBottom) / 2 - dp(14f)
        val lvl = if (listening) voiceLevel else 0f
        for (i in 2 downTo 1) {
            val pulse = if (listening) sin(now / 260.0 - i).toFloat() * dp(3f) else 0f
            val r = dp(34f) + i * (dp(11f) + lvl * dp(14f)) + pulse
            surface(c, RectF(cx - r, cy - r, cx + r, cy + r), r, lvl * 0.5f)
        }
        val r = dp(34f)
        surface(c, RectF(cx - r, cy - r, cx + r, cy + r), r, lvl, alpha(prefs.accent, if (listening) 220 else 150))
        icon(c, R.drawable.ic_mic, cx, cy, 30f, Color.WHITE)
        label(c, voiceText.takeLast(46), cx, gridBottom - dp(12f), dp(15f))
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
