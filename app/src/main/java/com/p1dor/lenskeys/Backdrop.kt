package com.p1dor.lenskeys

import android.content.Context
import android.graphics.*
import java.io.File

/** Подложка под стеклом: фото пользователя или сдержанная сцена с деталями, на которых видно преломление */
object Backdrop {
    fun file(c: Context) = File(c.filesDir, "backdrop.img")

    fun make(c: Context, style: Style, w: Int, h: Int, dim: Int): Pair<Bitmap, Bitmap> {
        val sharp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(sharp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val photo = if (style.photo) load(c, w, h) else null
        if (photo != null) {
            val s = maxOf(w.toFloat() / photo.width, h.toFloat() / photo.height)
            val m = Matrix().apply { setScale(s, s); postTranslate((w - photo.width * s) / 2, (h - photo.height * s) / 2) }
            cv.drawBitmap(photo, m, p)
            cv.drawColor(Color.argb(dim * 255 / 100, 0, 0, 0))
        } else {
            p.shader = LinearGradient(0f, 0f, w * 0.3f, h.toFloat(), style.top, style.bottom, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            p.shader = null
            // косые световые ленты и шары
            cv.save(); cv.rotate(-28f, w / 2f, h / 2f)
            p.color = style.line
            var x = -w * 0.5f
            var i = 0
            while (x < w * 1.5f) {
                val width = w * (if (i % 3 == 0) 0.07f else 0.018f)
                cv.drawRect(x, -h.toFloat(), x + width, h * 2f, p)
                x += width + w * 0.085f; i++
            }
            cv.restore()
            p.color = style.orb
            cv.drawCircle(w * 0.16f, h * 0.72f, w * 0.17f, p)
            cv.drawCircle(w * 0.82f, h * 0.3f, w * 0.12f, p)
        }
        val small = Bitmap.createScaledBitmap(sharp, maxOf(1, w / 8), maxOf(1, h / 8), true)
        val tiny = Bitmap.createScaledBitmap(small, maxOf(1, w / 24), maxOf(1, h / 24), true)
        val mid = Bitmap.createScaledBitmap(tiny, maxOf(1, w / 6), maxOf(1, h / 6), true)
        return sharp to Bitmap.createScaledBitmap(mid, w, h, true)
    }

    private fun load(c: Context, w: Int, h: Int): Bitmap? {
        val f = file(c)
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
