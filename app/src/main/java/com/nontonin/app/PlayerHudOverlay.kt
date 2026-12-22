package com.nontonin.app

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class PlayerHudOverlay(context: Context) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())

    // Vertical slider card (Brightness / Volume)
    private val sliderCard: LinearLayout
    private val sliderIcon: ImageView
    private val sliderTrack: FrameLayout
    private val sliderFill: View
    private val sliderPct: TextView

    // Horizontal scrub card
    private val seekCard: LinearLayout
    private val seekDeltaIcon: ImageView
    private val seekDeltaText: TextView
    private val seekTimeText: TextView
    private val seekTrack: FrameLayout
    private val seekFill: View

    // Center & Side action pills
    private val centerPill: LinearLayout
    private val centerPillIcon: ImageView
    private val centerPillText: TextView
    private val leftSeekPill: LinearLayout
    private val leftSeekText: TextView
    private val rightSeekPill: LinearLayout
    private val rightSeekText: TextView

    private val hideSliderRun = Runnable { fadeOut(sliderCard) }
    private val hideSeekRun = Runnable { fadeOut(seekCard) }
    private val hideCenterRun = Runnable { fadeOut(centerPill) }
    private val hideLeftRun = Runnable { fadeOut(leftSeekPill) }
    private val hideRightRun = Runnable { fadeOut(rightSeekPill) }

    init {
        isFocusable = false
        isClickable = false

        val trackH = dp(96)
        val trackW = dp(6)

        sliderCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = UiStyle.roundedBox(context, "#E60A0A0B", UiStyle.BORDER, 24, 1)
            visibility = View.GONE
            layoutParams = LayoutParams(dp(50), dp(176), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                marginEnd = dp(40)
            }
        }

        sliderIcon = UiStyle.iconView(context, R.drawable.ic_sun, 18, UiStyle.INK).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = dp(8)
        }

        sliderTrack = FrameLayout(context).apply {
            background = UiStyle.roundedBox(context, UiStyle.BORDER, UiStyle.BORDER, 99, 0)
            layoutParams = LinearLayout.LayoutParams(trackW, trackH)
        }

        sliderFill = View(context).apply {
            background = UiStyle.roundedBox(context, UiStyle.ACCENT, UiStyle.ACCENT, 99, 0)
            layoutParams = LayoutParams(trackW, trackH / 2, Gravity.BOTTOM)
        }
        sliderTrack.addView(sliderFill)

        sliderPct = TextView(context).apply {
            text = "50%"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = UiStyle.fontMono(context, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        sliderCard.addView(sliderIcon)
        sliderCard.addView(sliderTrack)
        sliderCard.addView(sliderPct)

        // Horizontal seek card
        seekCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumWidth = dp(230)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = UiStyle.roundedBox(context, "#E60A0A0B", UiStyle.ACCENT, 14, 1)
            visibility = View.GONE
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val seekTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        seekDeltaIcon = UiStyle.iconView(context, R.drawable.ic_fast_forward, 18, UiStyle.ACCENT_BRIGHT).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(8)
        }
        seekDeltaText = TextView(context).apply {
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = UiStyle.fontMono(context, bold = true)
            gravity = Gravity.CENTER
        }
        seekTopRow.addView(seekDeltaIcon)
        seekTopRow.addView(seekDeltaText)

        seekTimeText = TextView(context).apply {
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = UiStyle.fontMono(context)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }

        seekTrack = FrameLayout(context).apply {
            background = UiStyle.roundedBox(context, UiStyle.BORDER, UiStyle.BORDER, 99, 0)
            layoutParams = LinearLayout.LayoutParams(dp(190), dp(6)).apply { topMargin = dp(10) }
        }

        seekFill = View(context).apply {
            background = UiStyle.roundedBox(context, UiStyle.ACCENT, UiStyle.ACCENT, 99, 0)
            layoutParams = LayoutParams(0, dp(6), Gravity.START)
        }
        seekTrack.addView(seekFill)

        seekCard.addView(seekTopRow)
        seekCard.addView(seekTimeText)
        seekCard.addView(seekTrack)

        // Center Play/Pause badge
        centerPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(11), dp(20), dp(11))
            background = UiStyle.roundedBox(context, "#E60A0A0B", UiStyle.ACCENT, 99, 1)
            visibility = View.GONE
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        centerPillIcon = UiStyle.iconView(context, R.drawable.ic_pause, 17, UiStyle.ACCENT_BRIGHT).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(8)
        }
        centerPillText = TextView(context).apply {
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = UiStyle.fontMono(context, bold = true)
        }
        centerPill.addView(centerPillIcon)
        centerPill.addView(centerPillText)

        // Left double-tap pill
        leftSeekPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = UiStyle.roundedBox(context, "#E60A0A0B", UiStyle.ACCENT, 99, 1)
            visibility = View.GONE
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.START
            ).apply { marginStart = dp(44) }
        }
        leftSeekPill.addView(UiStyle.iconView(context, R.drawable.ic_rewind, 15, UiStyle.INK).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(6)
        })
        leftSeekText = TextView(context).apply {
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = UiStyle.fontMono(context, bold = true)
        }
        leftSeekPill.addView(leftSeekText)

        // Right double-tap pill
        rightSeekPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = UiStyle.roundedBox(context, "#E60A0A0B", UiStyle.ACCENT, 99, 1)
            visibility = View.GONE
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.END
            ).apply { marginEnd = dp(44) }
        }
        rightSeekText = TextView(context).apply {
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = UiStyle.fontMono(context, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        }
        rightSeekPill.addView(rightSeekText)
        rightSeekPill.addView(UiStyle.iconView(context, R.drawable.ic_fast_forward, 15, UiStyle.INK))

        addView(sliderCard)
        addView(seekCard)
        addView(centerPill)
        addView(leftSeekPill)
        addView(rightSeekPill)
    }

    private fun dp(v: Int): Int = UiStyle.dp(context, v)

    fun showBrightness(percent: Int) {
        val pct = percent.coerceIn(0, 100)
        val lp = sliderCard.layoutParams as LayoutParams
        lp.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        lp.marginStart = 0
        lp.marginEnd = dp(40)
        sliderCard.layoutParams = lp

        sliderIcon.setImageResource(R.drawable.ic_sun)
        sliderIcon.setColorFilter(Color.parseColor(UiStyle.INK))
        sliderPct.text = "$pct%"
        updateVerticalFill(pct)
        showCard(sliderCard, hideSliderRun, 950L)
    }

    fun showVolume(percent: Int) {
        val pct = percent.coerceIn(0, 100)
        val lp = sliderCard.layoutParams as LayoutParams
        lp.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        lp.marginEnd = 0
        lp.marginStart = dp(40)
        sliderCard.layoutParams = lp

        sliderIcon.setImageResource(if (pct == 0) R.drawable.ic_volume_mute else R.drawable.ic_volume)
        sliderIcon.setColorFilter(Color.parseColor(if (pct == 0) UiStyle.ACCENT_BRIGHT else UiStyle.INK))
        sliderPct.text = "$pct%"
        updateVerticalFill(pct)
        showCard(sliderCard, hideSliderRun, 950L)
    }

    fun showSeekScrub(deltaSec: Int, targetMs: Long, durationMs: Long, autoHide: Boolean = true) {
        val absSec = abs(deltaSec)
        val min = absSec / 60
        val sec = absSec % 60
        val deltaFormatted = String.format("%02d:%02d", min, sec)
        seekDeltaIcon.setImageResource(if (deltaSec < 0) R.drawable.ic_rewind else R.drawable.ic_fast_forward)
        seekDeltaText.text = when {
            deltaSec > 0 -> "+$deltaFormatted"
            deltaSec < 0 -> "-$deltaFormatted"
            else -> "00:00"
        }
        if (targetMs >= 0L && durationMs > 0L) {
            seekTimeText.visibility = View.VISIBLE
            seekTimeText.text = "${WatchHistoryStore.formatTime(targetMs)} / ${WatchHistoryStore.formatTime(durationMs)}"
            seekTrack.visibility = View.VISIBLE
            val ratio = (targetMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            val lp = seekFill.layoutParams
            lp.width = (dp(190) * ratio).toInt()
            seekFill.layoutParams = lp
        } else {
            seekTimeText.visibility = View.GONE
            seekTrack.visibility = View.GONE
        }
        seekCard.animate().cancel()
        seekCard.alpha = 1f
        seekCard.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeekRun)
        if (autoHide) {
            handler.postDelayed(hideSeekRun, 950L)
        }
    }

    fun showCenterAction(text: String, iconResId: Int? = null) {
        val resolvedIcon = iconResId ?: when {
            text.contains("pause", ignoreCase = true) -> R.drawable.ic_pause
            text.contains("play", ignoreCase = true) || text.contains("resum", ignoreCase = true) -> R.drawable.ic_play
            text.contains("quality", ignoreCase = true) -> R.drawable.ic_sliders
            else -> R.drawable.ic_play
        }
        centerPillIcon.setImageResource(resolvedIcon)
        centerPillIcon.setColorFilter(Color.parseColor(UiStyle.ACCENT_BRIGHT))
        centerPillText.text = text.trim()
        showCard(centerPill, hideCenterRun, 950L)
    }

    fun showSideSeek(isRight: Boolean, totalDeltaSec: Int) {
        val absVal = abs(totalDeltaSec)
        if (isRight) {
            rightSeekText.text = "+${absVal}s"
            showCard(rightSeekPill, hideRightRun, 950L)
        } else {
            leftSeekText.text = "-${absVal}s"
            showCard(leftSeekPill, hideLeftRun, 950L)
        }
    }

    fun cancelHide() {
        handler.removeCallbacks(hideSliderRun)
        handler.removeCallbacks(hideSeekRun)
    }

    fun hideNow() {
        handler.removeCallbacksAndMessages(null)
        sliderCard.visibility = View.GONE
        seekCard.visibility = View.GONE
        centerPill.visibility = View.GONE
        leftSeekPill.visibility = View.GONE
        rightSeekPill.visibility = View.GONE
    }

    private fun updateVerticalFill(pct: Int) {
        val maxH = dp(96)
        val lp = sliderFill.layoutParams
        lp.height = ((maxH * pct) / 100f).toInt().coerceIn(0, maxH)
        sliderFill.layoutParams = lp
    }

    private fun showCard(view: View, hideRun: Runnable, delayMs: Long) {
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        handler.removeCallbacks(hideRun)
        handler.postDelayed(hideRun, delayMs)
    }

    private fun fadeOut(view: View) {
        if (view.visibility != View.VISIBLE) return
        view.animate().alpha(0f).setDuration(180).withEndAction {
            view.visibility = View.GONE
        }.start()
    }
}
