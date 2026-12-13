package com.nightshift.tracker.alarm

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.nightshift.tracker.MainActivity
import com.nightshift.tracker.ai.ImportPrefs
import com.nightshift.tracker.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Gentle reminders through the shift, worked out on the phone with no AI:
 * "due in 10 min" before a job's time, and "have you chased it?" an hour after
 * a chase job came in, again each hour up to three times. Each one checks the
 * job is still open before it shows, so a finished job never nags.
 */
object Nudges {
    const val CHANNEL_ID = "nudges"
    private const val EXTRA_JOB_ID = "jobId"
    private const val EXTRA_KIND = "kind"
    private const val EXTRA_COUNT = "count"
    const val DUE = "due"
    const val CHASE = "chase"
    const val DUE_LEAD_MS = 10 * 60_000L
    const val CHASE_EVERY_MS = 60 * 60_000L
    const val CHASE_TIMES = 3

    fun ensureChannel(context: Context) {
        val channel =
            NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Due soon and have-you-chased reminders during the shift"
            }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun pending(context: Context, jobId: String, kind: String, count: Int = 1): PendingIntent {
        val intent =
            Intent(context, NudgeReceiver::class.java).apply {
                putExtra(EXTRA_JOB_ID, jobId)
                putExtra(EXTRA_KIND, kind)
                putExtra(EXTRA_COUNT, count)
            }
        return PendingIntent.getBroadcast(
            context,
            "nudge-$kind-$jobId".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun at(context: Context, millis: Long, pi: PendingIntent) {
        val am = context.getSystemService(AlarmManager::class.java)
        // Not exact: a reminder a minute late is fine, and it spares the battery.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
    }

    /** "Due in 10 min", for a job due at [dueAt]. Nothing if that is less than a minute away. */
    fun scheduleDue(context: Context, jobId: String, dueAt: Long) {
        val fireAt = dueAt - DUE_LEAD_MS
        if (fireAt < System.currentTimeMillis() + 60_000L) {
            cancelDue(context, jobId)
            return
        }
        at(context, fireAt, pending(context, jobId, DUE))
    }

    fun cancelDue(context: Context, jobId: String) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, jobId, DUE))
    }

    /** "Have you chased it?", an hour from now, then each hour up to [CHASE_TIMES] times. */
    fun scheduleChase(context: Context, jobId: String, count: Int = 1) {
        at(context, System.currentTimeMillis() + CHASE_EVERY_MS, pending(context, jobId, CHASE, count))
    }

    fun cancelAll(context: Context, jobId: String) {
        val am = context.getSystemService(AlarmManager::class.java)
        am.cancel(pending(context, jobId, DUE))
        am.cancel(pending(context, jobId, CHASE))
    }

    /** A job worth chasing: results, bloods, an ECG, or one whose words say chase or follow up. */
    fun isChase(jobType: String?, text: String): Boolean =
        jobType in setOf("bloods", "results_review", "ecg") ||
            Regex("""\b(chase|f/u|follow\s*up|check\s+(result|bloods|level))""", RegexOption.IGNORE_CASE).containsMatchIn(text)

    internal suspend fun show(context: Context, jobId: String, kind: String, count: Int) {
        if (!ImportPrefs.nudgesOn(context)) return
        run {
            val job = AppDatabase.get(context).jobDao().byId(jobId) ?: return
            if (job.status == 2) return
            val label = job.text.ifBlank { "A job" }
            val title =
                when (kind) {
                    DUE -> {
                        val due = job.timerEndAt ?: return
                        if (due < System.currentTimeMillis()) return
                        "Due in ${((due - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)} min"
                    }
                    else -> "Have you chased it?"
                }
            ensureChannel(context)
            val tap =
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            // The lock screen shows only "Nightshift reminder": the job names a patient.
            val public =
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Nightshift reminder")
                    .build()
            val n =
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(label)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(label))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(public)
                    .setAutoCancel(true)
                    .setContentIntent(tap)
                    .build()
            context.getSystemService(NotificationManager::class.java).notify("nudge-$kind-$jobId".hashCode(), n)
            if (kind == CHASE && count < CHASE_TIMES) scheduleChase(context, jobId, count + 1)
        }
    }

    internal fun kindOf(intent: Intent) = intent.getStringExtra(EXTRA_KIND).orEmpty()

    internal fun jobOf(intent: Intent) = intent.getStringExtra(EXTRA_JOB_ID).orEmpty()

    internal fun countOf(intent: Intent) = intent.getIntExtra(EXTRA_COUNT, 1)
}

class NudgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Nudges.show(context.applicationContext, Nudges.jobOf(intent), Nudges.kindOf(intent), Nudges.countOf(intent))
            } finally {
                done.finish()
            }
        }
    }
}
