package com.newlife.tv.record

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.newlife.tv.R
import com.newlife.tv.data.L
import com.newlife.tv.data.ProfileStore
import com.newlife.tv.data.Reminder
import com.newlife.tv.ui.MainActivity

/** Programme reminders: a notification two minutes before the programme starts. */
class ReminderReceiver : BroadcastReceiver() {

    companion object {
        private const val CHANNEL = "reminders"
        private const val BEFORE_MS = 2 * 60_000L

        private fun am(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        private fun pending(ctx: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, id, Intent(ctx, ReminderReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun schedule(ctx: Context, r: Reminder) {
            val at = maxOf(r.start - BEFORE_MS, System.currentTimeMillis() + 2000)
            val am = am(ctx)
            val pi = pending(ctx, r.id)
            when {
                Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms() -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                Build.VERSION.SDK_INT >= 23 -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else -> am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }

        fun cancel(ctx: Context, r: Reminder) = am(ctx).cancel(pending(ctx, r.id))

        fun rescheduleAll(ctx: Context) {
            val now = System.currentTimeMillis()
            ProfileStore.reminders.value.filter { it.start > now }.forEach { schedule(ctx, it) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        ProfileStore.init(context)
        val id = intent.getIntExtra("id", 0)
        val r = ProfileStore.reminders.value.firstOrNull { it.id == id } ?: return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders / التذكيرات", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle("⏰ " + r.title)
            .setContentText(L.t("يبدأ الساعة ", "Starts at ") + L.hm(r.start) + " — " + r.channel.title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { nm.notify(id, n) }
        ProfileStore.removeReminder(id)
    }
}
