package com.example.assistantmenu

import android.content.Context
import android.provider.Settings

/** True when the system has our accessibility service in its enabled list. */
fun isAssistantServiceEnabled(context: Context): Boolean {
    val raw = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    if (Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
        return false
    }
    val shortName = ".${AssistantService::class.java.simpleName}"
    return raw.split(':').any { entry ->
        entry.equals(shortName, ignoreCase = true) ||
            entry.equals("${context.packageName}/$shortName", ignoreCase = true)
    }
}
