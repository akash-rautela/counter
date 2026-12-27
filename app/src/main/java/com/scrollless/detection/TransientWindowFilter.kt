package com.scrollless.detection

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

/**
 * Identifies transient system windows (volume panel, notification shade/banner,
 * keyboard/IME, our own app) that must not be treated as leaving Instagram.
 */
object TransientWindowFilter {

    private val staticTransientPackages: Set<String> = setOf(
        "com.android.systemui",
        "android"
    )

    fun isTransient(
        context: Context,
        packageName: String?,
        isFullScreen: Boolean = false,
        className: String? = null
    ): Boolean {
        if (packageName.isNullOrBlank()) return true
        // Treat our own overlay windows as transient, but switching to any ScrollLess Activity
        // leaves Instagram/Lite/YouTube even if Android 15 edge-to-edge reports isFullScreen=false.
        if (packageName == context.packageName) {
            val isScrollLessActivity = className != null &&
                className.startsWith(context.packageName) &&
                className.endsWith("Activity")
            return !isFullScreen && !isScrollLessActivity
        }
        if (packageName in staticTransientPackages) return true

        val defaultImePackage = getDefaultImePackage(context)
        if (defaultImePackage != null && packageName == defaultImePackage) return true

        return false
    }

    private fun getDefaultImePackage(context: Context): String? {
        return try {
            val imeId = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            ) ?: return null
            ComponentName.unflattenFromString(imeId)?.packageName
        } catch (_: Exception) {
            null
        }
    }
}
