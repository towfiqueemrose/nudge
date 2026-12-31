package com.example.assistantmenu

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager

/**
 * Reads the effective sound mode from live system state instead of the last
 * value written by this app, so changes from Quick Settings, volume keys or DND
 * are reflected immediately.
 *
 * Returns one of AudioManager.RINGER_MODE_NORMAL / VIBRATE / SILENT.
 */
fun currentSoundMode(context: Context): Int {
    val audio = context.getSystemService(AudioManager::class.java)
    val notifications = context.getSystemService(NotificationManager::class.java)
    val ringer = runCatching { audio.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
    val filter = runCatching { notifications.currentInterruptionFilter }
        .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
    val ringVolume = runCatching { audio.getStreamVolume(AudioManager.STREAM_RING) }.getOrDefault(1)
    val notifVolume = runCatching { audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) }.getOrDefault(1)
    return when {
        ringer == AudioManager.RINGER_MODE_SILENT -> AudioManager.RINGER_MODE_SILENT
        filter == NotificationManager.INTERRUPTION_FILTER_NONE -> AudioManager.RINGER_MODE_SILENT
        ringer == AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
        // Our mute path without DND permission zeroes the ring/notification streams
        // while leaving audio.ringerMode == NORMAL.
        ringVolume == 0 && notifVolume == 0 -> AudioManager.RINGER_MODE_SILENT
        else -> AudioManager.RINGER_MODE_NORMAL
    }
}
