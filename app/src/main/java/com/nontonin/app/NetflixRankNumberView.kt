package com.nontonin.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

class NetflixRankNumberView(context: Context, private val rank: Int) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#141414")
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A7A82")
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val label = rank.toString()
        val textSize = if (rank >= 10) h * 0.72f else h * 0.96f
        fillPaint.textSize = textSize
        strokePaint.textSize = textSize
        strokePaint.strokeWidth = (h * (if (rank >= 10) 0.028f else 0.032f)).coerceAtLeast(2.5f)

        val fm = fillPaint.fontMetrics
        val baseline = h - fm.descent + (h * 0.06f)
        val cx = if (rank >= 10) w * 0.48f else w * 0.48f

        if (rank >= 10) {
            fillPaint.letterSpacing = -0.06f
            strokePaint.letterSpacing = -0.06f
        } else {
            fillPaint.letterSpacing = 0f
            strokePaint.letterSpacing = 0f
        }

        canvas.drawText(label, cx, baseline, strokePaint)
        canvas.drawText(label, cx, baseline, fillPaint)
    }
}
