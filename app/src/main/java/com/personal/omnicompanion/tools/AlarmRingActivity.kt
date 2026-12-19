package com.personal.omnicompanion.tools

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v6.5.0 — full-screen alarm ring surface. Launched by the full-screen-intent
 * notification (USE_FULL_SCREEN_INTENT, already declared) when the alarm
 * rings. Visual + controls only — the actual sound/vibration live in
 * [AlarmRinger] so `alarm_stop` can silence it from any context.
 *
 * showWhenLocked + turnScreenOn (manifest) → works with the screen off.
 */
class AlarmRingActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ALARM_ID = "ring_alarm_id"
        const val EXTRA_LABEL = "ring_label"
    }

    private var alarmId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alarmId = intent.getStringExtra(EXTRA_ALARM_ID) ?: AlarmRinger.ringingId
        val label = intent.getStringExtra(EXTRA_LABEL) ?: "Alarm"
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContent {
            RingSurface(
                label = label,
                snoozeMinutes = currentSnoozeMinutes(),
                onStop = {
                    AlarmScheduler.stopRinging(this)
                    finishAndRemoveTask()
                },
                onSnooze = {
                    AlarmScheduler.snooze(this, alarmId, null)
                    finishAndRemoveTask()
                }
            )
        }
    }

    private fun currentSnoozeMinutes(): Int {
        val id = alarmId ?: return 5
        return AlarmStore.list(this).firstOrNull { it.id == id }?.snoozeMinutes ?: 5
    }
}

@Composable
private fun RingSurface(
    label: String,
    snoozeMinutes: Int,
    onStop: () -> Unit,
    onSnooze: () -> Unit
) {
    Surface(color = Color(0xFF0A0D13)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()),
                fontSize = 72.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = label,
                fontSize = 18.sp,
                color = Color(0xFF9CA3AF),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(48.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(Color(0xFF4ADE80), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Transparent,
                        contentColor = Color(0xFF052E16)
                    ),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Text("STOP", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onSnooze,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1F2937),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
            ) {
                Text("SNOOZE +$snoozeMinutes MIN", fontSize = 15.sp)
            }
        }
    }
}
