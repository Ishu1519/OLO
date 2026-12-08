package com.qux.olo.data.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.qux.olo.data.AppKind
import com.qux.olo.data.MirroredNotification
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object NotificationBus {
    private val _events = MutableSharedFlow<MirroredNotification>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<MirroredNotification> = _events.asSharedFlow()

    fun push(notification: MirroredNotification) {
        _events.tryEmit(notification)
    }
}

/**
 * Real notification mirror. The user must grant Notification Access from the
 * Live Cast screen; if it is not granted the app simply keeps running.
 */
class OloNotificationListener : NotificationListenerService() {
    private var musicTracker: MusicSessionTracker? = null

    /** Exposed for the ViewModel to observe live media sessions. */
    val nowPlaying: kotlinx.coroutines.flow.StateFlow<MusicSessionTracker.NowPlaying?>
        get() = musicTracker?.nowPlaying
            ?: kotlinx.coroutines.flow.MutableStateFlow<MusicSessionTracker.NowPlaying?>(null)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        musicTracker = MusicSessionTracker(
            applicationContext,
            ComponentName(this, OloNotificationListener::class.java),
        )
        musicTracker?.start()
        activeTracker = musicTracker
    }

    override fun onListenerDisconnected() {
        musicTracker?.stop()
        if (activeTracker == musicTracker) activeTracker = null
        musicTracker = null
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        musicTracker?.stop()
        if (activeTracker == musicTracker) activeTracker = null
        musicTracker = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Play-Store-safe call control: only the native Answer / Decline
     * `Notification.Action.actionIntent` of the ringing call is invoked.
     * No CALL_PHONE permission and no reflection.
     */
    fun answerActiveCall(): Boolean = actOnCall(decline = false)

    fun declineActiveCall(): Boolean = actOnCall(decline = true)

    private fun actOnCall(decline: Boolean): Boolean {
        val notifications = runCatching { activeNotifications }.getOrNull() ?: return false
        val wanted = if (decline) DECLINE_WORDS else ANSWER_WORDS
        for (sbn in notifications) {
            val notification = sbn.notification ?: continue
            val template = notification.extras
                ?.getString(Notification.EXTRA_TEMPLATE)
                .orEmpty()
            val isCall = notification.category == Notification.CATEGORY_CALL ||
                template.contains("CallStyle", ignoreCase = true)
            if (!isCall) continue
            val actions = notification.actions ?: continue
            val action = actions.firstOrNull { candidate ->
                val title = candidate.title?.toString()?.lowercase().orEmpty()
                wanted.any { title.contains(it) }
            } ?: continue
            if (runCatching { action.actionIntent.send() }.isSuccess) return true
        }
        return false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras ?: return
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG))
            ?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val app = mapApp(sbn.packageName, notification.category) ?: return
        NotificationBus.push(
            MirroredNotification(
                app = app,
                sender = title.ifBlank { app.label },
                message = text.ifBlank { "New notification" },
                timestamp = System.currentTimeMillis(),
            )
        )
    }

    private fun mapApp(packageName: String, category: String?): AppKind? = when {
        packageName == "com.whatsapp" -> AppKind.WHATSAPP
        packageName.startsWith("com.instagram") -> AppKind.INSTAGRAM
        category == Notification.CATEGORY_CALL || category == Notification.CATEGORY_MESSAGE -> AppKind.CALLS
        packageName in CALL_PACKAGES -> AppKind.CALLS
        else -> null
    }

    companion object {
        /** Process-wide accessor for the active tracker. */
        @Volatile
        var activeTracker: MusicSessionTracker? = null
            private set

        @Volatile
        private var instance: OloNotificationListener? = null

        /** Called from the ViewModel when OLO reports BTN_CALL_PICK. */
        fun answerCall(): Boolean = instance?.answerActiveCall() ?: false

        /** Called from the ViewModel when OLO reports BTN_CALL_CUT. */
        fun declineCall(): Boolean = instance?.declineActiveCall() ?: false

        private val ANSWER_WORDS = listOf("answer", "accept", "pick up", "pickup")
        private val DECLINE_WORDS =
            listOf("decline", "reject", "hang up", "hangup", "end call", "dismiss")

        private val CALL_PACKAGES = setOf(
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.messaging",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.samsung.android.dialer",
            "org.telegram.messenger",
            "com.google.android.apps.messaging",
        )
    }
}

object NotificationAccess {
    fun isGranted(context: Context): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }.getOrDefault(false)

    fun openSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun component(context: Context): ComponentName =
        ComponentName(context, OloNotificationListener::class.java)
}
