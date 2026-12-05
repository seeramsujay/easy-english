package com.easyenglish.app.feature.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.easyenglish.app.MainActivity
import com.easyenglish.app.R

/** Phone-side effects of a call, kept behind an interface so the ViewModel is unit-testable. */
interface CallEnvironment {
    fun start(partnerName: String, speakerOn: Boolean)
    fun setSpeaker(on: Boolean)
    fun stop()
}

/** Voice-call audio mode, audio focus, speaker routing and the foreground service. */
class AndroidCallEnvironment(private val context: Context) : CallEnvironment {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private var previousMode = AudioManager.MODE_NORMAL
    private var active = false

    override fun start(partnerName: String, speakerOn: Boolean) {
        if (active) return
        active = true
        previousMode = audio.mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
            .also { audio.requestAudioFocus(it) }
        setSpeaker(speakerOn)
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, CallService::class.java).putExtra(CallService.EXTRA_PARTNER, partnerName),
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun setSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (on) {
                audio.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let(audio::setCommunicationDevice)
            } else {
                audio.clearCommunicationDevice()
            }
        } else {
            audio.isSpeakerphoneOn = on
        }
    }

    override fun stop() {
        if (!active) return
        active = false
        setSpeaker(false)
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        audio.mode = previousMode
        context.stopService(Intent(context, CallService::class.java))
    }
}

/**
 * Shows "Practice call in progress" and keeps microphone access while the learner glances at
 * another app. It does no work itself — the call lives in CallViewModel.
 */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val partner = intent?.getStringExtra(EXTRA_PARTNER).orEmpty().ifBlank { "your partner" }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Practice calls", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a practice call is active"
            },
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Practice call in progress")
            .setContentText("Talking with $partner · tap to return")
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_PARTNER = "partner"
        private const val CHANNEL = "calls"
        private const val NOTIFICATION_ID = 42
    }
}
