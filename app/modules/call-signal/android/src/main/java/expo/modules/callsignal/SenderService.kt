package expo.modules.callsignal

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Foreground service that plays a pattern as timed outgoing calls:
 * dial -> wait hold time -> hang up -> pause -> next symbol.
 *
 * Runs natively (not in JS) because the in-call screen pushes the app to the
 * background, where JS timers are unreliable. Uses TelecomManager.placeCall,
 * which is not an activity start, so it also works from the background.
 */
class SenderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var steps: List<SendStep> = emptyList()
    private var index = 0
    private var number = ""
    private var inCall = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("stopped")
            return START_NOT_STICKY
        }
        val num = intent?.getStringExtra(EXTRA_NUMBER)
        val pattern = intent?.getStringExtra(EXTRA_PATTERN)
        if (num.isNullOrBlank() || pattern.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val d = SenderTiming()
        val timing = SenderTiming(
            dotHoldMs = intent.getLongExtra("dotHoldMs", d.dotHoldMs),
            dashHoldMs = intent.getLongExtra("dashHoldMs", d.dashHoldMs),
            symbolWaitMs = intent.getLongExtra("symbolWaitMs", d.symbolWaitMs),
            groupWaitMs = intent.getLongExtra("groupWaitMs", d.groupWaitMs),
        )

        // A new send replaces one in progress.
        handler.removeCallbacksAndMessages(null)
        if (inCall) hangUp()

        number = num
        steps = SenderPlan.steps(pattern, timing)
        index = 0
        running = true

        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification("Праќам сигнал…"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
        runStep()
        return START_NOT_STICKY
    }

    private fun runStep() {
        if (index >= steps.size) {
            finish("done")
            return
        }
        val step = steps[index]
        val symbolsTotal = steps.count { it is SendStep.Call }
        val symbolsDone = steps.take(index).count { it is SendStep.Call }
        when (step) {
            is SendStep.Call -> {
                emit("calling", symbolsDone, symbolsTotal, step.symbol.toString())
                updateNotification("Ѕвонам ${symbolsDone + 1}/$symbolsTotal (${step.symbol})")
                if (!placeCall()) return
                handler.postDelayed({
                    hangUp()
                    index++
                    // let the line settle before the next step
                    handler.postDelayed({ runStep() }, SETTLE_MS)
                }, step.holdMs)
            }
            is SendStep.Wait -> {
                emit("waiting", symbolsDone, symbolsTotal, null)
                updateNotification("Пауза… ($symbolsDone/$symbolsTotal)")
                index++
                handler.postDelayed({ runStep() }, step.ms)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun placeCall(): Boolean {
        return try {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.placeCall(Uri.fromParts("tel", number, null), Bundle())
            inCall = true
            true
        } catch (e: SecurityException) {
            finish("error: нема дозвола за повици (CALL_PHONE)")
            false
        } catch (e: Exception) {
            finish("error: ${e.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun hangUp() {
        inCall = false
        if (Build.VERSION.SDK_INT < 28) return
        try {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.endCall()
        } catch (e: Exception) {
            finish("error: не можам да прекинам повик (ANSWER_PHONE_CALLS)")
        }
    }

    private fun finish(status: String) {
        handler.removeCallbacksAndMessages(null)
        if (inCall) hangUp()
        val total = steps.count { it is SendStep.Call }
        if (running) emit(status, if (status == "done") total else -1, total, null)
        running = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        running = false
        super.onDestroy()
    }

    // ---- notification --------------------------------------------------------

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Праќање сигнал", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, SenderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("Call Signal")
            .setContentText(text)
            .setOngoing(true)
            .addAction(0, "Стоп", stop)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun emit(status: String, done: Int, total: Int, symbol: String?) {
        CallSignalModule.emitSendProgress(status, done, total, symbol)
    }

    companion object {
        const val ACTION_STOP = "expo.modules.callsignal.STOP"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_PATTERN = "pattern"
        private const val CHANNEL = "call_signal_send"
        private const val NOTIF_ID = 4711
        private const val SETTLE_MS = 1_500L

        @Volatile var running = false
            private set
    }
}
