package com.example.overdex.comms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import com.example.overdex.MainActivity
import com.example.overdex.R
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

internal object TrainerCommsNotifications {
    const val CHANNEL = "trainer_comms_messages"
    private const val ACTION_OPEN = "com.example.overdex.OPEN_TRAINER_MESSAGE"
    private val documentId = Regex("[A-Za-z0-9_-]{1,80}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun preferences(context: Context) = context.getSharedPreferences("trainer_comms_alerts", Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun currentUser() = FirebaseAuth.getInstance().currentUser?.takeUnless { it.isAnonymous }
    private fun currentAccount() = currentUser()?.uid

    fun enabled(context: Context, accountId: String?): Boolean =
        accountId != null && preferences(context).getString("account", null) == accountId

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager(context).areNotificationsEnabled()

    fun ensureChannel(context: Context) {
        val bumper = Uri.Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(context.packageName)
            .appendPath("raw")
            .appendPath("droidball_edge_impact")
            .build()
        val channel = NotificationChannel(CHANNEL, "Trainer Comms", NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "New Trainer Comms messages"
        channel.setSound(bumper, AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build())
        channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        manager(context).createNotificationChannel(channel)
    }

    suspend fun setEnabled(context: Context, accountId: String, enable: Boolean) {
        val user = requireNotNull(currentUser()?.takeIf { it.uid == accountId }) { "The Trainer Comms account changed." }
        if (!enable) {
            clearLocal(context)
            val existing = preferences(context).getString("registrationToken", null) ?: return
            TrainerCommsPushWorker.register(user, existing, false)
            return
        }
        require(TrainerCommsPushWorker.configured) { "Message alerts aren’t configured in this build." }
        ensureChannel(context)
        require(canPost(context)) { "Allow Overdex notifications in Android settings first." }
        val token = FirebaseMessaging.getInstance().token.await()
        check(currentAccount() == accountId) { "The Trainer Comms account changed." }
        TrainerCommsPushWorker.register(user, token, true, preferences(context).getString("registrationToken", null))
        check(currentAccount() == accountId) { "The Trainer Comms account changed." }
        preferences(context).edit().putString("account", accountId).putString("registrationToken", token).apply()
    }

    fun refresh(context: Context, token: String? = null) {
        val app = context.applicationContext
        scope.launch {
            val user = currentUser() ?: return@launch
            val account = user.uid
            if (!TrainerCommsPushWorker.configured || !enabled(app, account) || !canPost(app)) return@launch
            runCatching {
                val current = token ?: FirebaseMessaging.getInstance().token.await()
                if (!enabled(app, account) || currentAccount() != account) return@launch
                val previous = preferences(app).getString("registrationToken", null)
                if (current != previous) {
                    TrainerCommsPushWorker.register(user, current, true, previous)
                    if (enabled(app, account) && currentAccount() == account) {
                        preferences(app).edit().putString("registrationToken", current).apply()
                    }
                }
            }
        }
    }

    fun clearLocal(context: Context) {
        preferences(context).edit().remove("account").apply()
        val notificationManager = manager(context)
        notificationManager.activeNotifications.filter { it.notification.channelId == CHANNEL }.forEach {
            notificationManager.cancel(it.tag, it.id)
        }
    }

    fun consumeOpenRequest(intent: Intent?): Pair<String, String>? {
        if (intent?.action != ACTION_OPEN) return null
        intent.action = null
        val account = intent.getStringExtra("account") ?: return null
        val conversation = intent.getStringExtra("conversation")?.takeIf(documentId::matches) ?: return null
        return account to conversation
    }

    @Synchronized
    fun showIncoming(context: Context, data: Map<String, String>) {
        if (data["kind"] != "trainer_comms") return
        val account = data["recipientId"] ?: return
        if (!enabled(context, account) || currentAccount() != account || !canPost(context)) return
        val conversation = data["conversationId"]?.takeIf(documentId::matches) ?: return
        val message = data["messageId"]?.takeIf(documentId::matches) ?: return
        val tag = "$account/$conversation/$message"
        val prefs = preferences(context)
        val recent = prefs.getString("recent", "").orEmpty().lineSequence().filter { it.isNotEmpty() }.toList()
        if (tag in recent) return

        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN
            this.data = Uri.Builder().scheme("overdex-notification").authority("trainer-comms")
                .appendPath(account).appendPath(conversation).build()
            putExtra("account", account)
            putExtra("conversation", conversation)
        }
        val open = PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_droidball_idle)
            .setContentTitle("Trainer Comms")
            .setContentText("New Trainer Comms message")
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            manager(context).notify(tag, 1, notification)
        } catch (_: SecurityException) {
            return // The permission can be revoked between checking and posting.
        }
        prefs.edit().putString("recent", (recent.takeLast(127) + tag).joinToString("\n")).apply()
    }
}

class TrainerCommsMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = TrainerCommsNotifications.refresh(applicationContext, token)

    override fun onMessageReceived(message: RemoteMessage) {
        TrainerCommsNotifications.showIncoming(applicationContext, message.data)
    }
}
