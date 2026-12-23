package com.scrollless.detection

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityManager

object AccessibilityStatusHelper {

    fun isServiceEnabledInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, ReelAccessibilityService::class.java)
        val expectedFlattened = expectedComponent.flattenToString()

        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentString = splitter.next()
            val enabledComponent = ComponentName.unflattenFromString(componentString)
            if (enabledComponent != null &&
                (enabledComponent == expectedComponent || componentString.equals(expectedFlattened, ignoreCase = true))
            ) {
                return true
            }
        }
        return false
    }

    fun isServiceRunningInManager(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        val expectedPackage = context.packageName
        val expectedClass = ReelAccessibilityService::class.java.name
        val enabledList = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabledList.any { info ->
            val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
            serviceInfo.packageName == expectedPackage && serviceInfo.name == expectedClass
        }
    }
}
