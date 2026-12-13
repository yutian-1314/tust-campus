package com.schedule.tust.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.schedule.tust.data.ZhidaoReminderStore

class ZhidaoBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) return
        ZhidaoReminderStore(context).all().filter { it.timeMillis > System.currentTimeMillis() }.forEach { item ->
            val pi = PendingIntent.getBroadcast(
                context, item.id.hashCode(),
                Intent(context, ZhidaoAlarmReceiver::class.java).putExtra("title", item.title),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.timeMillis, pi)
        }
    }
}
