package com.nontonin.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object NetflixMotion {
    const val BG_HOME = "#08080A"
    const val BG_DARK = "#0B0B0D"
    const val SURFACE_MODAL = "#181818"
    const val SURFACE_CHIP = "#242428"
    const val RED = "#E50914"
    const val GREEN_MATCH = "#46D369"
    const val TEXT_PRIMARY = "#FFFFFF"
    const val TEXT_SECONDARY = "#D4D4D8"
    const val TEXT_MUTED = "#A1A1AA"

    fun matchPercent(rating: String?): String {
        val n = rating?.toFloatOrNull() ?: return "Sub Indo"
        if (n <= 0f) return "Sub Indo"
        val pct = (n * 10f + 13f).toInt().coerceIn(75, 99)
        return "$pct% Match"
    }

    fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    fun formatRuntime(minutes: Int): String {
        if (minutes <= 0) return ""
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}j ${m}m"
            h > 0 -> "${h}j"
            else -> "${m}m"
        }
    }

    fun playNavSound(view: View) {
        try {
            view.playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN)
        } catch (_: Throwable) {}
    }

    // Single-owner tracker prevents TWO white focus rings staying stuck after scrolling/switching!
    private var activeResetFn: (() -> Unit)? = null

    fun clearActiveFocusVisual() {
        val fn = activeResetFn
        activeResetFn = null
        fn?.invoke()
    }

    fun attachTvFocus(
        view: View,
        normalBg: Drawable?,
        focusedBg: Drawable?,
        scale: Float = 1.06f,
        elevationDp: Int = 10,
        onFocusChangedExtra: ((Boolean) -> Unit)? = null
    ) {
        view.isFocusable = true
        view.isClickable = true
        val padL = view.paddingLeft
        val padT = view.paddingTop
        val padR = view.paddingRight
        val padB = view.paddingBottom
        val resetVisual = {
            view.background = normalBg
            view.setPadding(padL, padT, padR, padB)
            view.animate().cancel()
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationZ = 0f
        }
        view.background = normalBg
        view.setPadding(padL, padT, padR, padB)
        view.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                playNavSound(v)
                if (activeResetFn !== resetVisual) activeResetFn?.invoke()
                activeResetFn = resetVisual
                if (focusedBg != null) {
                    v.background = focusedBg
                    v.setPadding(padL, padT, padR, padB)
                }
                v.animate().cancel()
                v.animate().scaleX(scale).scaleY(scale)
                    .translationZ(UiStyle.dp(v.context, elevationDp).toFloat())
                    .setDuration(190L)
                    .setInterpolator(OvershootInterpolator(1.35f))
                    .start()
            } else {
                if (activeResetFn === resetVisual) activeResetFn = null
                v.background = normalBg
                v.setPadding(padL, padT, padR, padB)
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f).translationZ(0f)
                    .setDuration(130L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            onFocusChangedExtra?.invoke(hasFocus)
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                if (activeResetFn === resetVisual) activeResetFn = null
                resetVisual()
            }
        })
    }

    fun attachPosterFocus(
        card: View,
        ringView: View,
        scale: Float = 1.07f,
        overlay: View? = null
    ) {
        card.isFocusable = true
        card.isClickable = true
        val resetVisual = {
            ringView.visibility = View.GONE
            overlay?.animate()?.cancel()
            overlay?.alpha = 0f
            card.animate().cancel()
            card.scaleX = 1f
            card.scaleY = 1f
            card.translationZ = 0f
        }
        card.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                playNavSound(v)
                if (activeResetFn !== resetVisual) activeResetFn?.invoke()
                activeResetFn = resetVisual
                ringView.visibility = View.VISIBLE
                overlay?.animate()?.alpha(1f)?.setDuration(150L)?.start()
                v.animate().cancel()
                v.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .translationZ(UiStyle.dp(v.context, 16).toFloat())
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()
            } else {
                if (activeResetFn === resetVisual) activeResetFn = null
                ringView.visibility = View.GONE
                overlay?.animate()?.alpha(0f)?.setDuration(120L)?.start()
                v.animate().cancel()
                v.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationZ(0f)
                    .setDuration(130L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                if (activeResetFn === resetVisual) activeResetFn = null
                resetVisual()
            }
        })
    }

    fun animateEntrance(view: View, delayMs: Long = 0L, dyDp: Int = 14) {
        val dy = UiStyle.dp(view.context, dyDp).toFloat()
        view.alpha = 0f
        view.translationY = dy
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delayMs)
            .setDuration(280L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    fun bounceClick(view: View, action: () -> Unit) {
        view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(75L).withEndAction {
            view.animate()
                .scaleX(if (view.hasFocus()) 1.06f else 1f)
                .scaleY(if (view.hasFocus()) 1.06f else 1f)
                .setDuration(95L)
                .withEndAction { action() }
                .start()
        }.start()
    }

    fun focusRingDrawable(context: Context, radiusDp: Int = 7, strokeDp: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = UiStyle.dp(context, radiusDp).toFloat()
            setStroke(UiStyle.dp(context, strokeDp), Color.WHITE)
        }
    }

    fun startKenBurns(imageView: ImageView): ObjectAnimator {
        return ObjectAnimator.ofFloat(imageView, View.SCALE_X, 1.0f, 1.08f).apply {
            duration = 16000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val s = it.animatedValue as Float
                imageView.scaleY = s
            }
            start()
        }
    }

    fun buildShimmerBlock(context: Context, radiusDp: Int = 6): View {
        return View(context).apply {
            background = UiStyle.roundedBox(context, "#23232A", "#23232A", radiusDp, 0)
            val anim = ObjectAnimator.ofFloat(this, View.ALPHA, 0.45f, 0.92f).apply {
                duration = 950L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
            tag = anim
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { anim.start() }
                override fun onViewDetachedFromWindow(v: View) { anim.cancel() }
            })
        }
    }

    fun buildLaunchCurtain(context: Context, title: String, subtitle: String, posterUrl: String?): FrameLayout {
        val dp = { v: Int -> UiStyle.dp(context, v) }
        val overlay = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#F20B0B0D"))
            isClickable = true
            isFocusable = true
            alpha = 0f
            animate().alpha(1f).setDuration(180L).start()
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        if (!posterUrl.isNullOrBlank()) {
            val iv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(120), dp(180)).apply { bottomMargin = dp(18) }
                UiStyle.clipRounded(this, 8)
            }
            PosterLoader.load(posterUrl, iv)
            ObjectAnimator.ofFloat(iv, View.SCALE_X, 0.98f, 1.04f).apply {
                duration = 1100L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { iv.scaleY = it.animatedValue as Float }
                start()
            }
            col.addView(iv)
        }
        col.addView(TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = UiStyle.fontBody(context, 700)
            gravity = Gravity.CENTER
            setPadding(dp(24), 0, dp(24), dp(6))
        })
        col.addView(TextView(context).apply {
            text = subtitle
            setTextColor(Color.parseColor("#B3B3B3"))
            textSize = 13.5f
            typeface = UiStyle.fontBody(context, 500)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        })
        val barTrack = FrameLayout(context).apply {
            background = UiStyle.roundedBox(context, "#30FFFFFF", "#00000000", 99, 0)
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(4))
            UiStyle.clipRounded(this, 99)
        }
        val barFill = View(context).apply {
            background = UiStyle.roundedBox(context, RED, "#00000000", 99, 0)
            layoutParams = FrameLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        barTrack.addView(barFill)
        ObjectAnimator.ofFloat(barFill, View.TRANSLATION_X, -dp(90).toFloat(), dp(220).toFloat()).apply {
            duration = 950L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        col.addView(barTrack)
        overlay.addView(col)
        return overlay
    }

    fun buildMetaBadgeRow(
        context: Context,
        rating: String?,
        year: String?,
        quality: String?,
        isSeries: Boolean,
        large: Boolean = false,
        certification: String? = null,
        runtimeMinutes: Int = 0
    ): LinearLayout {
        val dp = { v: Int -> UiStyle.dp(context, v) }
        val fs = if (large) 15f else 13f
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = matchPercent(rating)
                setTextColor(Color.parseColor(GREEN_MATCH))
                textSize = fs
                typeface = UiStyle.fontBody(context, 700)
                setPadding(0, 0, dp(10), 0)
            })
            if (!year.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = year
                    setTextColor(Color.parseColor("#E5E5E5"))
                    textSize = fs
                    typeface = UiStyle.fontBody(context, 500)
                    setPadding(0, 0, dp(8), 0)
                })
            }
            if (!certification.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = certification
                    setTextColor(Color.parseColor("#E5E5E5"))
                    textSize = if (large) 11f else 10f
                    typeface = UiStyle.fontBody(context, 700)
                    setPadding(dp(6), dp(1), dp(6), dp(2))
                    background = UiStyle.roundedBox(context, "#1CFFFFFF", "#66FFFFFF", 3, 1)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(8) }
                })
            }
            val rt = formatRuntime(runtimeMinutes)
            if (rt.isNotBlank()) {
                addView(TextView(context).apply {
                    text = rt
                    setTextColor(Color.parseColor("#D4D4D8"))
                    textSize = if (large) 13.5f else 12f
                    typeface = UiStyle.fontBody(context, 500)
                    setPadding(0, 0, dp(8), 0)
                })
            }
            addView(TextView(context).apply {
                text = quality?.ifBlank { "HD" } ?: "HD"
                setTextColor(Color.WHITE)
                textSize = if (large) 11f else 10f
                typeface = UiStyle.fontBody(context, 700)
                setPadding(dp(7), dp(1), dp(7), dp(2))
                background = UiStyle.roundedBox(context, "#18FFFFFF", "#70FFFFFF", 3, 1)
            })
            addView(TextView(context).apply {
                text = if (isSeries) "Series" else "Movie"
                setTextColor(Color.parseColor("#D4D4D8"))
                textSize = if (large) 13.5f else 12f
                typeface = UiStyle.fontBody(context, 500)
                setPadding(dp(8), 0, 0, 0)
            })
        }
    }

    fun roundedFrame(context: Context, radiusDp: Int): FrameLayout {
        val r = UiStyle.dp(context, radiusDp).toFloat()
        return object : FrameLayout(context) {
            private val path = android.graphics.Path()
            private val rect = android.graphics.RectF()
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                val saved = canvas.save()
                rect.set(0f, 0f, width.toFloat(), height.toFloat())
                path.reset()
                path.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW)
                canvas.clipPath(path)
                super.dispatchDraw(canvas)
                canvas.restoreToCount(saved)
            }
        }
    }

    fun buildNetflixWordmark(context: Context, heightDp: Int): TextView {
        return TextView(context).apply {
            text = "NONTONIN"
            setTextColor(Color.parseColor(RED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (heightDp * 0.74f).coerceAtLeast(13f))
            typeface = UiStyle.fontDisplayBold(context)
            letterSpacing = 0.08f
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.CENTER
            setShadowLayer(10f, 0f, 3f, Color.parseColor("#88000000"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                UiStyle.dp(context, heightDp)
            )
        }
    }

    /**
     * Cinematic Netflix Play transition: zooms smoothly into the exact Play button
     * coordinates while darkening to pure black, then triggers launch.
     */
    fun zoomIntoPlayAndFade(
        rootContainer: ViewGroup,
        targetView: View?,
        onDarkReady: () -> Unit
    ): View {
        val blackScrim = View(rootContainer.context).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val contentChild = if (rootContainer.childCount > 0) rootContainer.getChildAt(0) else null
        if (contentChild != null && targetView != null && targetView.width > 0) {
            val rootLoc = IntArray(2)
            val tgtLoc = IntArray(2)
            rootContainer.getLocationInWindow(rootLoc)
            targetView.getLocationInWindow(tgtLoc)
            val px = (tgtLoc[0] - rootLoc[0] + targetView.width / 2f).coerceIn(0f, rootContainer.width.toFloat())
            val py = (tgtLoc[1] - rootLoc[1] + targetView.height / 2f).coerceIn(0f, rootContainer.height.toFloat())
            contentChild.pivotX = px
            contentChild.pivotY = py
            // Subtle GPU-friendly zoom keeps frame pacing smooth on mobile & TV without double-fade blink.
            contentChild.animate().cancel()
            contentChild.animate()
                .scaleX(1.06f)
                .scaleY(1.06f)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }
        rootContainer.addView(blackScrim)
        blackScrim.animate()
            .alpha(1f)
            .setDuration(180L)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.1f))
            .withEndAction { onDarkReady() }
            .start()
        return blackScrim
    }

    fun resetZoomState(rootContainer: ViewGroup, scrim: View?) {
        if (rootContainer.childCount > 0) {
            val contentChild = rootContainer.getChildAt(0)
            contentChild.animate().cancel()
            contentChild.scaleX = 1f
            contentChild.scaleY = 1f
            contentChild.alpha = 1f
        }
        if (scrim != null) {
            scrim.animate().cancel()
            rootContainer.removeView(scrim)
        }
    }

    fun animatePageSwap(view: View) {
        view.animate().cancel()
        view.alpha = 0.08f
        view.translationY = UiStyle.dp(view.context, 14).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    fun animateSlideDown(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = -UiStyle.dp(view.context, 16).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    fun animateModalEntrance(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.scaleX = 0.93f
        view.scaleY = 0.93f
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(0.85f))
            .start()
    }

    fun animateStaggeredGrid(grid: ViewGroup, maxItems: Int = 18, stepMs: Long = 22L) {
        val count = minOf(grid.childCount, maxItems)
        val dy = UiStyle.dp(grid.context, 12).toFloat()
        for (i in 0 until count) {
            val child = grid.getChildAt(i)
            child.animate().cancel()
            child.alpha = 0.1f
            child.scaleX = 0.94f
            child.scaleY = 0.94f
            child.translationY = dy
            child.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setStartDelay(i * stepMs)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }
    }

    fun animateStaggeredChildren(container: ViewGroup, maxItems: Int = 10, stepMs: Long = 35L) {
        val count = minOf(container.childCount, maxItems)
        val dy = UiStyle.dp(container.context, 10).toFloat()
        for (i in 0 until count) {
            val child = container.getChildAt(i)
            child.animate().cancel()
            child.alpha = 0.12f
            child.translationY = dy
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(i * stepMs)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }
    }
}
