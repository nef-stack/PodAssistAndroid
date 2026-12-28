package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.example.data.EventSeverity
import com.example.data.PodVoiceRuntimeBus

/**
 * Lightweight NotificationListenerService used strictly as an official Android security token
 * for MediaSessionManager.getActiveSessions(). Never reads or stores notification text — its
 * sole purpose is letting AirPodsBridgeService forward single-press (Play/Pause) and double-press
 * (Next) to the active music player while intercepting triple-press (Previous) for Gemini.
 */
class PodVoiceMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaSessionProxy.listenerConnected = true
        PodVoiceRuntimeBus.log(
            "MEDIA-PROXY",
            "Доступ к медиасессиям активен — перехват работает поверх музыки",
            EventSeverity.SUCCESS,
        )
    }

    override fun onListenerDisconnected() {
        MediaSessionProxy.listenerConnected = false
        super.onListenerDisconnected()
    }
}

object MediaSessionProxy {

    @Volatile
    var listenerConnected: Boolean = false

    fun isNotificationListenerEnabled(context: Context): Boolean {
        if (listenerConnected) return true
        val enabledListeners = try {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        } catch (_: Exception) {
            null
        } ?: return false
        val expected = ComponentName(context, PodVoiceMediaListenerService::class.java)
        return enabledListeners.split(':').any { entry ->
            val cn = ComponentName.unflattenFromString(entry)
            cn == expected || entry.contains(expected.className)
        }
    }

    fun openNotificationListenerSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getThirdPartySessions(context: Context): List<MediaController> {
        if (!isNotificationListenerEnabled(context)) return emptyList()
        val msm = context.getSystemService(MediaSessionManager::class.java) ?: return emptyList()
        val component = ComponentName(context, PodVoiceMediaListenerService::class.java)
        return try {
            msm.getActiveSessions(component)
                .filter { it.packageName != context.packageName }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun findActiveThirdPartyPlayer(context: Context): MediaController? {
        val sessions = getThirdPartySessions(context)
        if (sessions.isEmpty()) return null
        return sessions.firstOrNull { isPlayingState(it.playbackState?.state) }
            ?: sessions.firstOrNull()
    }

    fun hasActiveThirdPartyPlayback(context: Context): Boolean {
        return getThirdPartySessions(context).any { isPlayingState(it.playbackState?.state) }
    }

    fun forwardPlayPause(context: Context): Boolean {
        val target = findActiveThirdPartyPlayer(context) ?: return false
        return try {
            if (isPlayingState(target.playbackState?.state)) {
                target.transportControls.pause()
                PodVoiceRuntimeBus.log("MEDIA-PROXY", "Пауза → ${target.packageName}", EventSeverity.INFO)
            } else {
                target.transportControls.play()
                PodVoiceRuntimeBus.log("MEDIA-PROXY", "Воспроизведение → ${target.packageName}", EventSeverity.INFO)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun forwardPlay(context: Context): Boolean {
        val target = findActiveThirdPartyPlayer(context) ?: return false
        return try {
            target.transportControls.play()
            PodVoiceRuntimeBus.log("MEDIA-PROXY", "Воспроизведение → ${target.packageName}", EventSeverity.INFO)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun forwardPause(context: Context): Boolean {
        val target = findActiveThirdPartyPlayer(context) ?: return false
        return try {
            target.transportControls.pause()
            PodVoiceRuntimeBus.log("MEDIA-PROXY", "Пауза → ${target.packageName}", EventSeverity.INFO)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun forwardNext(context: Context): Boolean {
        val target = findActiveThirdPartyPlayer(context) ?: return false
        return try {
            target.transportControls.skipToNext()
            PodVoiceRuntimeBus.log("MEDIA-PROXY", "Следующий трек → ${target.packageName}", EventSeverity.INFO)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isPlayingState(state: Int?): Boolean {
        return state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_BUFFERING ||
            state == PlaybackState.STATE_FAST_FORWARDING ||
            state == PlaybackState.STATE_REWINDING
    }
}
