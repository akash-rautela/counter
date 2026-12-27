package com.scrollless.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.scrollless.preferences.AppPreferences
import com.scrollless.preferences.UserSettings
import com.scrollless.ui.views.BonesView

object ThemeHelper {
    fun apply(themePreference: String, customPrimary: Int = AppPreferences.DEFAULT_CUSTOM_PRIMARY) {
        val mode = when (themePreference) {
            AppPreferences.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AppPreferences.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            AppPreferences.THEME_CUSTOM -> {
                if (ColorUtils.calculateLuminance(customPrimary) > 0.5) {
                    AppCompatDelegate.MODE_NIGHT_NO
                } else {
                    AppCompatDelegate.MODE_NIGHT_YES
                }
            }
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }
}

/**
 * Lightweight offline Custom Theme applier.
 * Maps the user's chosen Primary (background), Secondary (surface/cards), and Tertiary (accent)
 * colours across an Activity's live view hierarchy with automatic readable text contrast.
 */
object CustomThemeHelper {

    val PRESET_COLORS: List<Pair<String, Int>> = listOf(
        "Midnight" to 0xFF171522.toInt(),
        "Deep Slate" to 0xFF1E293B.toInt(),
        "Forest" to 0xFF142721.toInt(),
        "Burgundy" to 0xFF2B1420.toInt(),
        "Plum Card" to 0xFF262238.toInt(),
        "Warm Paper" to 0xFFF7F6FA.toInt(),
        "Mint Mist" to 0xFFEAF7F1.toInt(),
        "Soft Sky" to 0xFFEBF3FF.toInt(),
        "Lavender" to 0xFFB9A5FF.toInt(),
        "Indigo" to 0xFF6366F1.toInt(),
        "Emerald" to 0xFF10B981.toInt(),
        "Coral" to 0xFFF97316.toInt(),
        "Rose" to 0xFFE11D48.toInt(),
        "Gold" to 0xFFF59E0B.toInt(),
        "Cyan" to 0xFF06B6D4.toInt(),
        "Teal" to 0xFF14B8A6.toInt()
    )

    fun applyIfCustom(activity: Activity, settings: UserSettings) {
        if (settings.themePreference != AppPreferences.THEME_CUSTOM) return
        val primary = settings.customPrimaryColor
        val secondary = settings.customSecondaryColor
        val tertiary = settings.customTertiaryColor
        val isLightBg = ColorUtils.calculateLuminance(primary) > 0.5
        val isLightCard = ColorUtils.calculateLuminance(secondary) > 0.5
        val textPrimary = if (isLightCard) 0xFF111113.toInt() else 0xFFF5F5F7.toInt()
        val textSecondary = if (isLightCard) 0xFF52525B.toInt() else 0xFFB8B8C2.toInt()
        val onAccent = if (ColorUtils.calculateLuminance(tertiary) > 0.52) 0xFF171522.toInt() else 0xFFFFFFFF.toInt()
        val stroke = ColorUtils.blendARGB(secondary, textPrimary, 0.16f)

        activity.window.setBackgroundDrawable(ColorDrawable(primary))
        @Suppress("DEPRECATION")
        activity.window.statusBarColor = primary
        @Suppress("DEPRECATION")
        activity.window.navigationBarColor = primary
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = isLightBg
            isAppearanceLightNavigationBars = isLightBg
        }

        val root = activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) ?: return
        root.setBackgroundColor(primary)
        tintTree(root, primary, secondary, tertiary, textPrimary, textSecondary, onAccent, stroke)
    }

    private fun tintTree(
        view: View,
        primary: Int,
        secondary: Int,
        tertiary: Int,
        textPrimary: Int,
        textSecondary: Int,
        onAccent: Int,
        stroke: Int
    ) {
        // Never alter BonesView colours (spec requires fixed palette in all themes).
        if (view is BonesView) return

        val bg = view.background
        when {
            bg is GradientDrawable -> {
                val mutated = bg.mutate() as GradientDrawable
                val density = view.resources.displayMetrics.density
                mutated.setColor(secondary)
                mutated.setStroke((1f * density).toInt(), stroke)
            }
            bg is ColorDrawable && view.layoutParams?.height == (1 * view.resources.displayMetrics.density).toInt() -> {
                view.setBackgroundColor(stroke)
            }
        }

        when (view) {
            is SwitchMaterial -> {
                view.thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Color.WHITE, Color.WHITE)
                )
                view.trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(tertiary, ColorUtils.blendARGB(secondary, textPrimary, 0.25f))
                )
            }
            is Button -> {
                val tint = view.backgroundTintList?.defaultColor
                val isFilledAccent = tint != null && view.background !is android.graphics.drawable.RippleDrawable
                if (isFilledAccent) {
                    view.backgroundTintList = ColorStateList.valueOf(tertiary)
                    view.setTextColor(onAccent)
                } else {
                    view.setTextColor(tertiary)
                }
            }
            is TextView -> {
                val current = view.currentTextColor
                val curLum = ColorUtils.calculateLuminance(current)
                // Keep warning/danger colors intact; tint neutral text and accent labels.
                val red = Color.red(current)
                val green = Color.green(current)
                val blue = Color.blue(current)
                val isSemanticAlert = (red > 190 && green < 100 && blue < 100) || (red > 200 && green in 100..180 && blue < 60)
                val isIndigoAccent = blue > 170 && blue > green + 30
                if (!isSemanticAlert) {
                    view.setTextColor(
                        when {
                            isIndigoAccent -> tertiary
                            curLum in 0.14..0.42 -> textSecondary
                            else -> textPrimary
                        }
                    )
                }
            }
            is ProgressBar -> {
                view.progressTintList = ColorStateList.valueOf(tertiary)
            }
            is ImageView -> {
                val cur = view.imageTintList?.defaultColor
                if (cur != null) {
                    view.imageTintList = ColorStateList.valueOf(textPrimary)
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                tintTree(view.getChildAt(i), primary, secondary, tertiary, textPrimary, textSecondary, onAccent, stroke)
            }
        }
    }
}
