package com.scrollless.detection

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class InstagramVersionInfo(
    val packageName: String = DetectionSignatures.INSTAGRAM_PACKAGE,
    val isInstalled: Boolean,
    val versionName: String?,
    val versionCode: Long?,
    val isTested: Boolean
)

object InstagramVersionHelper {

    fun getInstalledVersion(context: Context): InstagramVersionInfo =
        getInstalledVersionFor(context, DetectionSignatures.INSTAGRAM_PACKAGE)

    fun getInstalledLiteVersion(context: Context): InstagramVersionInfo =
        getInstalledVersionFor(context, DetectionSignatures.INSTAGRAM_LITE_PACKAGE)

    fun getInstalledYouTubeVersion(context: Context): InstagramVersionInfo =
        getInstalledVersionFor(context, DetectionSignatures.YOUTUBE_PACKAGE)

    fun getInstalledVersionFor(context: Context, packageName: String): InstagramVersionInfo {
        return try {
            val pm = context.packageManager
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            val versionName = packageInfo.versionName
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }
            val isTested = when (packageName) {
                DetectionSignatures.INSTAGRAM_LITE_PACKAGE ->
                    DetectionSignatures.isInstagramLiteVersionTested(versionName)
                DetectionSignatures.YOUTUBE_PACKAGE ->
                    DetectionSignatures.isYouTubeVersionTested(versionName)
                else -> DetectionSignatures.isInstagramVersionTested(versionName)
            }
            InstagramVersionInfo(
                packageName = packageName,
                isInstalled = true,
                versionName = versionName,
                versionCode = versionCode,
                isTested = isTested
            )
        } catch (_: PackageManager.NameNotFoundException) {
            InstagramVersionInfo(
                packageName = packageName,
                isInstalled = false,
                versionName = null,
                versionCode = null,
                isTested = false
            )
        }
    }
}
