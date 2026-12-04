package expo.modules.callsignal

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Declared in the manifest. PHONE_STATE is on Android's implicit-broadcast
 * exemption list, so this fires even when the app is not running.
 */
class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

        val tracker = RingTracker(context)
        val ringEnded = tracker.onPhoneState(state, number, now())
        if (ringEnded) {
            // Re-armed after every ring: fires only after a full "end of message" silence.
            val delay = tracker.config.groupGapMaxMs + 2_000
            val req = OneTimeWorkRequestBuilder<FlushWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("call_signal_flush", ExistingWorkPolicy.REPLACE, req)
        }
    }

    companion object {
        /** Monotonic-ish wall clock; elapsedRealtime is immune to clock changes. */
        fun now(): Long = SystemClock.elapsedRealtime()
    }
}

class FlushWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val decoded = RingTracker(applicationContext).flush(CallStateReceiver.now())
        decoded.forEach { notify(it) }
        decoded.forEach { CallSignalModule.emit(it) }
        return Result.success()
    }

    private fun notify(sig: DecodedSignal) {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("call_signal", "Сигнали од повици", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val n = NotificationCompat.Builder(applicationContext, "call_signal")
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(sig.text)
            .setContentText("Шема: ${sig.groups.joinToString(" | ")} (${sig.ringCount} ѕвонења)")
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), n)
    }
}
