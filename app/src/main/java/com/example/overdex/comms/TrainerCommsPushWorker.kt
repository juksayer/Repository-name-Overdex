package com.example.overdex.comms

import com.example.overdex.BuildConfig
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object TrainerCommsPushWorker {
    private val origin = BuildConfig.TRAINER_COMMS_WORKER_URL
    val configured: Boolean get() = origin.isNotEmpty()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun register(user: FirebaseUser, token: String, enabled: Boolean, previous: String? = null) {
        val status = post(user, "/device", JSONObject()
            .put("token", token).put("enabled", enabled).put("previousToken", previous))
        require(status in 200..299) {
            if (status == 403) "Set up your Trainer Comms profile first."
            else "Could not update message alerts. Try again."
        }
    }

    /** Push is best effort. Firestore has already confirmed the message independently. */
    fun notifySent(user: FirebaseUser, message: CommsMessage) {
        if (!configured) return
        val body = JSONObject()
            .put("conversationId", message.conversationId).put("messageId", message.id)
        scope.launch {
            repeat(3) { attempt ->
                val status = try {
                    post(user, "/message", body)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    if (failure !is IOException) return@launch
                    503
                }
                if (status != 429 && status < 500) return@launch
                if (attempt < 2) delay((attempt + 1) * 1_000L)
            }
        }
    }

    private suspend fun post(user: FirebaseUser, path: String, body: JSONObject): Int {
        require(configured) { "Message alerts aren’t configured in this build." }
        val idToken = requireNotNull(user.getIdToken(false).await().token) { "Sign in to Trainer Comms again." }
        val connection = URL(origin + path).openConnection() as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Authorization", "Bearer $idToken")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.doOutput = true
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }
}
