package com.personal.omnicompanion.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.personal.omnicompanion.core.LogBus

/**
 * v6.5.0 — alarm fire + ring-control receiver (manifest-registered).
 *
 * Actions:
 *  - ACTION_FIRE         → ring + chained re-arm (AlarmScheduler.onFire)
 *  - ACTION_RING_STOP    → silence now
 *  - ACTION_RING_SNOOZE  → silence + re-arm in def.snooze_minutes
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            AlarmScheduler.ACTION_FIRE -> {
                val id = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) ?: return
                LogBus.log("AlarmReceiver: FIRE '$id'")
                AlarmScheduler.onFire(ctx, id)
            }
            AlarmRinger.ACTION_RING_STOP -> {
                AlarmScheduler.stopRinging(ctx)
                LogBus.log("AlarmReceiver: ring STOP via notification action")
            }
            AlarmRinger.ACTION_RING_SNOOZE -> {
                AlarmScheduler.snooze(ctx, null, null)
                LogBus.log("AlarmReceiver: ring SNOOZE via notification action")
            }
        }
    }
}
