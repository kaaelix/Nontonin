package com.nontonin.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View

class CursorOverlayView(context: Context) : View(context) {
    var cursorX = 400f
    var cursorY = 300f
    var cursorVisible = false

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCE50914")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF5F5F7")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = Runnable {
        cursorVisible = false
        invalidate()
    }

    init {
        isFocusable = false
        isClickable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            cursorX = w / 2f
            cursorY = h / 2f
        }
    }

    fun moveBy(dx: Float, dy: Float): Pair<Int, Int> {
        var scrollX = 0
        var scrollY = 0
        cursorX += dx
        cursorY += dy
        val edge = 48f
        if (cursorY < edge && dy < 0) scrollY = dy.toInt() * 3
        else if (cursorY > height - edge && dy > 0) scrollY = dy.toInt() * 3
        if (cursorX < edge && dx < 0) scrollX = dx.toInt() * 2
        else if (cursorX > width - edge && dx > 0) scrollX = dx.toInt() * 2
        cursorX = cursorX.coerceIn(14f, (width - 14f).coerceAtLeast(14f))
        cursorY = cursorY.coerceIn(14f, (height - 14f).coerceAtLeast(14f))
        bumpVisibility()
        return Pair(scrollX, scrollY)
    }

    fun bumpVisibility() {
        cursorVisible = true
        invalidate()
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, 5000L)
    }

    fun hideNow() {
        handler.removeCallbacks(autoHide)
        cursorVisible = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!cursorVisible) return
        canvas.drawCircle(cursorX, cursorY, 16f, fillPaint)
        canvas.drawCircle(cursorX, cursorY, 16f, ringPaint)
        canvas.drawCircle(cursorX, cursorY, 3.5f, dotPaint)
    }
}
