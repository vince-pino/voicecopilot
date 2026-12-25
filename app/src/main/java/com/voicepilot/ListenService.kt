package com.voicepilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the microphone open so "Pilot" works while you are in another app.
 *
 * Android allows microphone access from a service only when the service was started while the
 * app was on screen, so this is started by the Settings screen, never from the background.
 */
class ListenService : Service() {
    @Volatile
    private var running = true
    private var worker: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = NotificationChannel(
            CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW
        ).apply { description = getString(R.string.channel_description) }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)

        val stop = PendingIntent.getBroadcast(
            this, 0, Intent(this, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val note: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.listening_title))
            .setContentText(getString(R.string.listening_text))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, note)
        }
        Session.listening = true
        if (!allowed()) {
            Session.say("Microphone permission is missing")
            return START_NOT_STICKY
        }
        if (worker == null) {
            worker = Thread({ handsFreeLoop() }, "pilot-listener").apply { isDaemon = true; start() }
        }
        PhoneService.instance?.showBubble()
        return START_STICKY
    }

    private fun allowed() =
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Listens, matches your voice, and runs what you said after "Pilot". */
    private fun handsFreeLoop() {
        val prefs = Prefs(this)
        val llm = Llm(prefs)
        while (running) {
            if (Session.busy || prefs.voiceprint == null || prefs.apiKey.isEmpty()) {
                Thread.sleep(500)
                continue
            }
            val pcm = try {
                // A long window: on a phone, a short one cuts you off mid-sentence.
                Mic.recordOne(timeoutMs = 20000, minVoicedFrames = 40)
            } catch (e: Exception) {
                Session.say("Microphone error: ${e.message}")
                Thread.sleep(2000)
                continue
            } ?: continue

            val voice = try {
                VoiceId.verify(this, prefs, pcm)
            } catch (e: Exception) {
                Session.say("Voice check failed")
                continue
            }
            if (!voice.ok) continue // not you: say nothing, do nothing

            val heard = try {
                llm.transcribe(pcm)
            } catch (e: InterruptedException) {
                continue
            } catch (e: Exception) {
                Session.say(e.message ?: "Transcription failed")
                continue
            }
            val command = Commands.afterWake(heard) ?: continue
            if (command.isBlank()) continue
            if (Commands.isStop(command)) {
                Session.cancel()
                continue
            }
            Session.run(this, command, prefs)
        }
    }

    override fun onDestroy() {
        running = false
        Session.listening = false
        Session.stopTask()
        PhoneService.instance?.hideBubble()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "listening"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ListenService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ListenService::class.java))
        }
    }
}
