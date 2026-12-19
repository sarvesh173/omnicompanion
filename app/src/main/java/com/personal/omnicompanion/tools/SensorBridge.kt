package com.personal.omnicompanion.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v6.5.0 — hardware sensor tools (MCP sensors_*).
 *
 * The health-relevant hardware layer the user asked about (body temperature,
 * heart-rate when the device has the sensor, ambient readings):
 *  - sensors_list: which health-relevant sensors exist on this device
 *  - sensors_read: one-shot read of every available sensor in the set
 *
 * Permissions: BODY_SENSORS (+BACKGROUND), HIGH_SAMPLING_RATE_SENSORS — all
 * declared; hardware availability decides what actually returns data.
 * A missing sensor is reported honestly (absent), never faked.
 */
object SensorBridge {

    /** Health-relevant sensor set — name shown + Sensor type constant. */
    private val INTERESTING: List<Pair<String, Int>> = listOf(
        "heart_rate" to Sensor.TYPE_HEART_RATE,
        "ambient_temperature" to Sensor.TYPE_AMBIENT_TEMPERATURE,
        "relative_humidity" to Sensor.TYPE_RELATIVE_HUMIDITY,
        "pressure" to Sensor.TYPE_PRESSURE,
        "light" to Sensor.TYPE_LIGHT,
        "step_counter" to Sensor.TYPE_STEP_COUNTER,
        "step_detector" to Sensor.TYPE_STEP_DETECTOR,
        "accelerometer" to Sensor.TYPE_ACCELEROMETER,
        "gyroscope" to Sensor.TYPE_GYROSCOPE,
        "magnetometer" to Sensor.TYPE_MAGNETIC_FIELD,
        "proximity" to Sensor.TYPE_PROXIMITY
    )

    private fun sensorManager(ctx: Context): SensorManager =
        ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    /** sensors_list: available sensors with vendor/resolution/range metadata. */
    fun list(ctx: Context): JSONObject {
        val sm = sensorManager(ctx)
        val arr = JSONArray()
        INTERESTING.forEach { (name, type) ->
            val s: Sensor? = sm.getDefaultSensor(type)
            val o = JSONObject().put("name", name)
            if (s == null) {
                o.put("present", false)
            } else {
                o.put("present", true)
                    .put("vendor", s.vendor)
                    .put("resolution", s.resolution.toDouble())
                    .put("max_range", s.maximumRange.toDouble())
                    .put("power_ma", s.power.toDouble())
            }
            arr.put(o)
        }
        return JSONObject().put("ok", true).put("sensors", arr)
    }

    /**
     * sensors_read: one-shot sample of every present sensor in the set.
     * Registers a listener, collects the last event per sensor for up to
     * [timeoutMs], then returns. No data sensor = reported, not faked.
     */
    fun read(ctx: Context, timeoutMs: Int): JSONObject {
        val sm = sensorManager(ctx)
        val timeout = timeoutMs.coerceIn(500, 5000)
        val present = INTERESTING.mapNotNull { (name, type) ->
            sm.getDefaultSensor(type)?.let { name to it }
        }
        if (present.isEmpty()) {
            return JSONObject()
                .put("ok", true)
                .put("samples", JSONArray())
                .put("note", "no sensors from the health-relevant set present on this device")
        }

        val readings = ConcurrentHashMap<String, Pair<FloatArray, Long>>() // values + event nanoStamp
        val done = CountDownLatch(present.size)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                event ?: return
                val idx = present.indexOfFirst { it.second === event.sensor }
                if (idx >= 0) {
                    readings[present[idx].first] = event.values.copyOf() to event.timestamp
                    done.countDown()
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { /* unused */ }
        }
        present.forEach { (_, s) ->
            sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_NORMAL)
        }
        val all = done.await(timeout.toLong(), TimeUnit.MILLISECONDS)
        present.forEach { (_, s) -> sm.unregisterListener(listener, s) }

        val arr = JSONArray()
        present.forEach { (name, s) ->
            val o = JSONObject().put("name", name).put("type", s.stringType)
            val r = readings[name]
            if (r == null) {
                o.put("sampled", false)
            } else {
                o.put("sampled", true)
                    .put("values", JSONArray().apply { r.first.forEach { v -> put(v.toDouble()) } })
                    .put("event_ns", r.second)
            }
            arr.put(o)
        }
        LogBus.log("SensorBridge: read ${readings.size}/${present.size} sensors")
        return JSONObject()
            .put("ok", true)
            .put("complete", all)
            .put("samples", arr)
    }
}
