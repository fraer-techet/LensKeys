package com.p1dor.lenskeys

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View

private fun View.dp(v: Float) = v * resources.displayMetrics.density

/** Переключатель в стиле iOS: ползунок растягивается на ходу */
class GlassSwitch(c: Context, private var on: Boolean, private val accent: Int, private val changed: (Boolean) -> Unit) : View(c) {
    private var pos = if (on) 1f else 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { setOnClickListener { toggle() } }

    private fun toggle() {
        on = !on
        changed(on)
        ValueAnimator.ofFloat(pos, if (on) 1f else 0f).apply {
            duration = 280
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
        }.start()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(58f).toInt(), dp(36f).toInt())

    override fun onDraw(canvas: Canvas) {
        paint.color = Color.rgb(57, 57, 62)
        canvas.drawRoundRect(0f, dp(2f), width.toFloat(), height - dp(2f), dp(16f), dp(16f), paint)
        paint.color = accent; paint.alpha = (255 * pos).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(0f, dp(2f), width.toFloat(), height - dp(2f), dp(16f), dp(16f), paint)
        val stretch = (1f - kotlin.math.abs(pos - 0.5f) * 2f).coerceAtLeast(0f) * dp(9f)
        val x = dp(4f) + pos * (width - dp(36f))
        paint.color = Color.WHITE
        canvas.drawRoundRect(x - stretch * pos, dp(4f), x + dp(28f) + stretch * (1 - pos), height - dp(4f), dp(14f), dp(14f), paint)
    }
}

/** Ползунок: при касании капля увеличивается и становится прозрачной */
class GlassSlider(
    c: Context, private val min: Int, private val max: Int, private var value: Int,
    private val accent: Int, private val changed: (Int) -> Unit,
) : View(c) {
    private var held = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(44f).toInt())

    override fun onDraw(canvas: Canvas) {
        val pad = dp(22f); val cy = height / 2f
        val x = pad + (value - min).toFloat() / (max - min) * (width - pad * 2)
        paint.style = Paint.Style.FILL; paint.color = Color.rgb(57, 57, 62)
        canvas.drawRoundRect(pad, cy - dp(3f), width - pad, cy + dp(3f), dp(3f), dp(3f), paint)
        paint.color = accent
        canvas.drawRoundRect(pad, cy - dp(3f), x, cy + dp(3f), dp(3f), dp(3f), paint)
        val hw = dp(if (held) 21f else 16f); val hh = dp(if (held) 15f else 11f)
        paint.color = if (held) 0x40FFFFFF else Color.WHITE
        canvas.drawRoundRect(x - hw, cy - hh, x + hw, cy + hh, hh, hh, paint)
        if (held) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1.5f); paint.color = Color.WHITE
            canvas.drawRoundRect(x - hw, cy - hh, x + hw, cy + hh, hh, hh, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        held = e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE
        if (held) {
            parent.requestDisallowInterceptTouchEvent(true)
            val pad = dp(22f)
            val f = ((e.x - pad) / (width - pad * 2)).coerceIn(0f, 1f)
            val v = min + Math.round(f * (max - min))
            if (v != value) { value = v; changed(v) }
        }
        invalidate()
        return true
    }
}
