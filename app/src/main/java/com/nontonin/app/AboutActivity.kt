package com.nontonin.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class AboutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun buildUi() {
        val isTv = UiStyle.isTv(this)
        val padH = if (isTv) dp(32) else dp(16)
        val padV = if (isTv) dp(24) else dp(12)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.BG))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, dp(32))
        }
        UiStyle.applySafeInsets(this, root, padH, padV, padH, dp(32))

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val backBtn = UiStyle.circleIconButton(
            this,
            R.drawable.ic_back,
            fillHex = UiStyle.SURFACE,
            strokeHex = UiStyle.BORDER,
            tintHex = UiStyle.INK,
            sizeDp = 36,
            iconSizeDp = 18
        ) { finish() }.apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(12)
        }
        val heading = TextView(this).apply {
            text = "About & Documentation"
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = UiStyle.fontDisplayBold(this@AboutActivity)
        }
        topBar.addView(backBtn)
        topBar.addView(heading)
        root.addView(topBar)

        // Brand Hero Card
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            UiStyle.clipRounded(this, 16)
            background = UiStyle.roundedBox(this@AboutActivity, UiStyle.SURFACE, UiStyle.BORDER, 16, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        heroCard.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.ACCENT))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        })

        val heroBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val badge = UiStyle.createMirunemaLogoTile(this, 48, darkTile = true).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(12)
        }
        val brandMeta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brandMeta.addView(TextView(this).apply {
            text = "NONTONIN"
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = UiStyle.fontDisplayBold(this@AboutActivity)
            letterSpacing = 0.08f
        })
        brandMeta.addView(TextView(this).apply {
            text = "v2.0 · MOBILE & ANDROID TV"
            setTextColor(Color.parseColor(UiStyle.ACCENT_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = UiStyle.fontMono(this@AboutActivity, bold = true)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = UiStyle.roundedBox(this@AboutActivity, UiStyle.ACCENT_TINT, UiStyle.ACCENT, 6, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        brandRow.addView(badge)
        brandRow.addView(brandMeta)
        heroBody.addView(brandRow)
        heroBody.addView(TextView(this).apply {
            text = "Pemutar film & serial untuk HP dan Android TV."
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = UiStyle.fontBody(this@AboutActivity)
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        heroCard.addView(heroBody)
        root.addView(heroCard)

        // Controls & Gestures Guide
        addSectionHeader(root, "KONTROL & GESTUR")
        val gestureCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            UiStyle.clipRounded(this, 14)
            background = UiStyle.roundedBox(this@AboutActivity, UiStyle.SURFACE, UiStyle.BORDER, 14, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val gestures = listOf(
            "Single Tap" to "Toggle / auto-hide OSD controls",
            "2x Tap Center" to "Play / Pause video safely",
            "2x Tap L / R" to "Seek backward or forward (custom step)",
            "Swipe Left" to "Adjust screen brightness slider",
            "Swipe Right" to "Adjust media volume slider",
            "TV D-Pad" to "Navigate rails & seek with arrow keys"
        )
        gestures.forEachIndexed { idx, (key, desc) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            val keyPill = TextView(this).apply {
                text = key
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(UiStyle.INK))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = UiStyle.fontMono(this@AboutActivity, bold = true)
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = UiStyle.roundedBox(this@AboutActivity, UiStyle.SURFACE_2, UiStyle.BORDER, 6, 1)
                layoutParams = LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(12)
                }
            }
            val descView = TextView(this).apply {
                text = desc
                setTextColor(Color.parseColor(UiStyle.INK_2))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = UiStyle.fontBody(this@AboutActivity)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(keyPill)
            row.addView(descView)
            gestureCard.addView(row)
            if (idx < gestures.lastIndex) addDivider(gestureCard)
        }
        root.addView(gestureCard)

        // Architecture Overview
        addSectionHeader(root, "FITUR")
        val archCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            UiStyle.clipRounded(this, 14)
            background = UiStyle.roundedBox(this@AboutActivity, UiStyle.SURFACE, UiStyle.BORDER, 14, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val docs = listOf(
            Triple("01", "Server Streaming", "Mendukung server P2P, HYDRAX, CAST, dan mirror anime dalam satu daftar."),
            Triple("02", "Kontrol Pemutar", "Pengaturan kecepatan, kualitas video, PiP, dan lanjutkan tontonan otomatis."),
            Triple("03", "Blokir Iklan & Popup", "Menahan popup, redirect keluar, dan domain iklan di dalam aplikasi."),
            Triple("04", "Riwayat Lokal", "Riwayat tonton, watchlist, dan pencarian tersimpan di perangkat.")
        )
        docs.forEachIndexed { idx, (num, dTitle, dDesc) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(11), dp(12), dp(11))
            }
            val numBox = TextView(this).apply {
                text = num
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(UiStyle.ACCENT_BRIGHT))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = UiStyle.fontMono(this@AboutActivity, bold = true)
                background = UiStyle.roundedBox(this@AboutActivity, UiStyle.ACCENT_TINT, UiStyle.ACCENT, 7, 1)
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) }
            }
            val txtCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            txtCol.addView(TextView(this).apply {
                text = dTitle
                setTextColor(Color.parseColor(UiStyle.INK))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = UiStyle.fontBody(this@AboutActivity, 600)
            })
            txtCol.addView(TextView(this).apply {
                text = dDesc
                setTextColor(Color.parseColor(UiStyle.MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = UiStyle.fontBody(this@AboutActivity)
                setLineSpacing(dp(2).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            })
            row.addView(numBox)
            row.addView(txtCol)
            archCard.addView(row)
            if (idx < docs.lastIndex) addDivider(archCard)
        }
        root.addView(archCard)

        // Prominent Footnote Card
        val creditCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = UiStyle.roundedBox(this@AboutActivity, UiStyle.SURFACE, UiStyle.ACCENT, 14, 1)
        }
        val creditBadge = UiStyle.createMirunemaLogoTile(this, 32, darkTile = false).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(12)
        }
        val creditText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        creditText.addView(TextView(this).apply {
            text = "Made by dzalik"
            setTextColor(Color.parseColor(UiStyle.ACCENT_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = UiStyle.fontDisplayBold(this@AboutActivity)
        })
        creditText.addView(TextView(this).apply {
            text = "Nontonin · Film, Series & Anime"
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontBody(this@AboutActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        })
        creditCard.addView(creditBadge)
        creditCard.addView(creditText)
        root.addView(creditCard)

        scroll.addView(root)
        setContentView(scroll)
        UiStyle.applySafeInsets(this, root, padH, padV, padH, dp(32))
        NetflixMotion.animateStaggeredChildren(root)
    }

    private fun addSectionHeader(root: LinearLayout, title: String) {
        root.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor(UiStyle.ACCENT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = UiStyle.fontMono(this@AboutActivity, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                bottomMargin = dp(6)
            }
        })
    }

    private fun addDivider(card: LinearLayout) {
        card.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.BORDER))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            }
        })
    }
}
