package com.nontonin.app

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object UiStyle {
    const val BG = "#0A0A0B"
    const val RAIL = "#0D0D0F"
    const val SURFACE = "#141416"
    const val SURFACE_2 = "#1E1E22"
    const val SURFACE_FOCUS = "#25252B"
    const val INK = "#F5F5F7"
    const val INK_2 = "#A1A1AA"
    const val MUTED = "#71717A"
    const val ACCENT = "#E50914"
    const val ACCENT_DEEP = "#B20710"
    const val ACCENT_BRIGHT = "#FF4D57"
    const val ACCENT_TINT = "#2B0B0E"
    const val ACCENT_INK = "#FFFFFF"
    const val CTA_WHITE = "#FFFFFF"
    const val CTA_WHITE_INK = "#0A0A0B"
    const val BORDER = "#2A2A30"
    const val STAR_GOLD = "#FBBF24"

    @Volatile private var tfDisplayBold: Typeface? = null
    @Volatile private var tfDisplayMedium: Typeface? = null
    @Volatile private var tfBodyBase: Typeface? = null
    @Volatile private var tfBodyMedium: Typeface? = null
    @Volatile private var tfBodySemiBold: Typeface? = null
    @Volatile private var tfBodyBold: Typeface? = null
    @Volatile private var tfMonoReg: Typeface? = null
    @Volatile private var tfMonoBold: Typeface? = null

    fun fontDisplayBold(context: Context): Typeface {
        tfDisplayBold?.let { return it }
        return loadFont(context, R.font.bebas_neue, Typeface.DEFAULT_BOLD).also { tfDisplayBold = it }
    }

    fun fontDisplayMedium(context: Context): Typeface {
        tfDisplayMedium?.let { return it }
        return loadFont(context, R.font.bebas_neue, Typeface.DEFAULT_BOLD).also { tfDisplayMedium = it }
    }

    fun fontBody(context: Context, weight: Int = 400): Typeface {
        return when {
            weight >= 700 -> tfBodyBold ?: weightedInter(context, 700).also { tfBodyBold = it }
            weight >= 600 -> tfBodySemiBold ?: weightedInter(context, 600).also { tfBodySemiBold = it }
            weight >= 500 -> tfBodyMedium ?: weightedInter(context, 500).also { tfBodyMedium = it }
            else -> tfBodyBase ?: loadFont(context, R.font.inter_var, Typeface.SANS_SERIF).also { tfBodyBase = it }
        }
    }

    fun fontMono(context: Context, bold: Boolean = false): Typeface {
        return if (bold) {
            tfMonoBold ?: loadFont(context, R.font.space_mono_bold, Typeface.MONOSPACE).also { tfMonoBold = it }
        } else {
            tfMonoReg ?: loadFont(context, R.font.space_mono_regular, Typeface.MONOSPACE).also { tfMonoReg = it }
        }
    }

    private fun weightedInter(context: Context, weight: Int): Typeface {
        val base = tfBodyBase ?: loadFont(context, R.font.inter_var, Typeface.SANS_SERIF).also { tfBodyBase = it }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, weight, false)
        } else {
            Typeface.create(base, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun loadFont(context: Context, resId: Int, fallback: Typeface): Typeface {
        return try {
            context.resources.getFont(resId)
        } catch (_: Throwable) {
            fallback
        }
    }

    fun isTv(context: Context): Boolean {
        val uiMode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            @Suppress("DEPRECATION")
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    }

    fun dp(context: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    fun safeColor(hex: String, fallback: Int = Color.TRANSPARENT): Int {
        val trimmed = hex.trim()
        val normalized = if (trimmed.length == 4 && trimmed.startsWith("#")) {
            "#${trimmed[1]}${trimmed[1]}${trimmed[2]}${trimmed[2]}${trimmed[3]}${trimmed[3]}"
        } else {
            trimmed
        }
        return try {
            Color.parseColor(normalized)
        } catch (_: Throwable) {
            fallback
        }
    }

    fun roundedBox(
        context: Context,
        fillHex: String,
        strokeHex: String = BORDER,
        radiusDp: Int = 10,
        strokeDp: Int = 1
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(safeColor(fillHex))
            cornerRadius = dp(context, radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(context, strokeDp), safeColor(strokeHex, Color.DKGRAY))
        }
    }

    fun verticalGradient(topHex: String, midHex: String, bottomHex: String, radiusPx: Float = 0f): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(safeColor(topHex), safeColor(midHex), safeColor(bottomHex))
        ).apply {
            if (radiusPx > 0f) cornerRadius = radiusPx
        }
    }

    fun horizontalGradient(leftHex: String, midHex: String, rightHex: String, radiusPx: Float = 0f): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(safeColor(leftHex), safeColor(midHex), safeColor(rightHex))
        ).apply {
            if (radiusPx > 0f) cornerRadius = radiusPx
        }
    }

    fun animateTvFocus(view: View, hasFocus: Boolean, scale: Float = 1.055f, elevationDp: Int = 10) {
        val targetScale = if (hasFocus) scale else 1f
        val targetZ = if (hasFocus) dp(view.context, elevationDp).toFloat() else 0f
        view.animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .translationZ(targetZ)
            .setDuration(if (hasFocus) 130L else 110L)
            .start()
    }

    fun clipRounded(view: View, radiusDp: Int) {
        val rPx = dp(view.context, radiusDp).toFloat()
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, rPx)
            }
        }
        view.clipToOutline = true
    }

    fun iconView(context: Context, resId: Int, sizeDp: Int, tintHex: String? = null): ImageView {
        val px = dp(context, sizeDp)
        return ImageView(context).apply {
            setImageResource(resId)
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (tintHex != null) {
                setColorFilter(Color.parseColor(tintHex))
            }
            layoutParams = LinearLayout.LayoutParams(px, px)
        }
    }

    fun createMirunemaLogoTile(context: Context, sizeDp: Int = 30, darkTile: Boolean = true): FrameLayout {
        val px = dp(context, sizeDp)
        val iconPx = (px * 0.62f).toInt().coerceAtLeast(dp(context, 14))
        return FrameLayout(context).apply {
            if (darkTile) {
                background = roundedBox(context, SURFACE, BORDER, (sizeDp * 0.24f).toInt().coerceAtLeast(6), 1)
                clipRounded(this, (sizeDp * 0.24f).toInt().coerceAtLeast(6))
            }
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_mirunema_mark)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(
                    if (darkTile) iconPx else px,
                    if (darkTile) iconPx else px,
                    Gravity.CENTER
                )
            })
            layoutParams = ViewGroup.MarginLayoutParams(px, px)
        }
    }

    fun attachPressScale(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
            }
            false
        }
    }

    fun iconPillButton(
        context: Context,
        iconResId: Int? = null,
        label: String,
        fillHex: String,
        strokeHex: String = BORDER,
        fgHex: String = INK,
        iconSizeDp: Int = 15,
        radiusDp: Int = 9,
        padH: Int = 14,
        padV: Int = 9,
        textSizeSp: Float = 13f,
        mono: Boolean = false,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(context, padH), dp(context, padV), dp(context, padH), dp(context, padV))
            background = roundedBox(context, fillHex, strokeHex, radiusDp, 1)
            attachPressScale(this)
            setOnFocusChangeListener { _, hasFocus ->
                background = roundedBox(
                    context,
                    fillHex,
                    if (hasFocus) "#FFFFFF" else strokeHex,
                    radiusDp,
                    if (hasFocus) 3 else 1
                )
                animateTvFocus(this, hasFocus, scale = 1.07f, elevationDp = 8)
            }
            setOnClickListener { onClick() }

            if (iconResId != null) {
                val ico = iconView(context, iconResId, iconSizeDp, fgHex).apply {
                    if (label.isNotEmpty()) {
                        (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(context, 7)
                    }
                }
                addView(ico)
            }
            if (label.isNotEmpty()) {
                addView(TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor(fgHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                    typeface = if (mono) fontMono(context, bold = true) else fontBody(context, 600)
                    isSingleLine = true
                })
            }
        }
    }

    fun circleIconButton(
        context: Context,
        iconResId: Int,
        fillHex: String = "#CC0A0A0B",
        strokeHex: String = BORDER,
        tintHex: String = INK,
        sizeDp: Int = 36,
        iconSizeDp: Int = 18,
        onClick: () -> Unit
    ): FrameLayout {
        val sz = dp(context, sizeDp)
        val ipx = dp(context, iconSizeDp)
        return FrameLayout(context).apply {
            isFocusable = true
            isClickable = true
            background = roundedBox(context, fillHex, strokeHex, 99, 1)
            attachPressScale(this)
            layoutParams = ViewGroup.MarginLayoutParams(sz, sz)
            addView(ImageView(context).apply {
                setImageResource(iconResId)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setColorFilter(Color.parseColor(tintHex))
                layoutParams = FrameLayout.LayoutParams(ipx, ipx, Gravity.CENTER)
            })
            setOnFocusChangeListener { _, hasFocus ->
                background = roundedBox(context, fillHex, if (hasFocus) ACCENT else strokeHex, 99, if (hasFocus) 2 else 1)
            }
            setOnClickListener { onClick() }
        }
    }

    @Suppress("DEPRECATION")
    fun applySystemBarStyle(activity: Activity) {
        val w = activity.window
        try {
            w.statusBarColor = Color.parseColor(BG)
            w.navigationBarColor = Color.parseColor(BG)
        } catch (_: Throwable) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val attrs = w.attributes
                attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                w.attributes = attrs
            } catch (_: Throwable) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.decorView.post {
                try {
                    w.insetsController?.setSystemBarsAppearance(
                        0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    )
                } catch (_: Throwable) {}
            }
        }
    }

    private fun extractSafeInsets(insets: WindowInsets): IntArray {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ins = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val cutout = insets.displayCutout
                @Suppress("DEPRECATION")
                intArrayOf(
                    maxOf(insets.systemWindowInsetLeft, cutout?.safeInsetLeft ?: 0),
                    maxOf(insets.systemWindowInsetTop, cutout?.safeInsetTop ?: 0),
                    maxOf(insets.systemWindowInsetRight, cutout?.safeInsetRight ?: 0),
                    maxOf(insets.systemWindowInsetBottom, cutout?.safeInsetBottom ?: 0)
                )
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
        } catch (_: Throwable) {
            intArrayOf(0, 0, 0, 0)
        }
    }

    fun applySafeInsets(
        activity: Activity,
        targetView: View,
        baseLeft: Int,
        baseTop: Int,
        baseRight: Int,
        baseBottom: Int
    ) {
        applySystemBarStyle(activity)
        targetView.setOnApplyWindowInsetsListener { v, insets ->
            val safe = extractSafeInsets(insets)
            val nl = baseLeft + safe[0]
            val nt = baseTop + safe[1]
            val nr = baseRight + safe[2]
            val nb = baseBottom + safe[3]
            if (v.paddingLeft != nl || v.paddingTop != nt || v.paddingRight != nr || v.paddingBottom != nb) {
                v.setPadding(nl, nt, nr, nb)
            }
            insets
        }
        targetView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.requestApplyInsets()
            }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        if (targetView.isAttachedToWindow) {
            targetView.requestApplyInsets()
        }
    }

    fun applyCutoutMargins(
        view: View,
        baseLeft: Int,
        baseTop: Int,
        baseRight: Int,
        baseBottom: Int
    ) {
        view.setOnApplyWindowInsetsListener { v, insets ->
            val safe = extractSafeInsets(insets)
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                val nl = baseLeft + safe[0]
                val nt = baseTop + safe[1]
                val nr = baseRight + safe[2]
                val nb = baseBottom + safe[3]
                val curL = if (lp.isMarginRelative) lp.marginStart else lp.leftMargin
                val curR = if (lp.isMarginRelative) lp.marginEnd else lp.rightMargin
                if (lp.topMargin != nt || lp.bottomMargin != nb || curL != nl || curR != nr) {
                    lp.topMargin = nt
                    lp.bottomMargin = nb
                    if (lp.isMarginRelative) {
                        lp.marginStart = nl
                        lp.marginEnd = nr
                    } else {
                        lp.leftMargin = nl
                        lp.rightMargin = nr
                    }
                    v.layoutParams = lp
                }
            }
            insets
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.requestApplyInsets()
            }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        if (view.isAttachedToWindow) {
            view.requestApplyInsets()
        }
    }
}
