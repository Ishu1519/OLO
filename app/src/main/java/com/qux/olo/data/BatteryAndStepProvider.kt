package com.qux.olo.data

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Real phone battery + step-counter bridge. Every permission/sensor check is
 * defensive: the UI falls back to the simulated demo counters if anything is
 * unavailable or denied.
 */
class BatteryAndStepProvider(private val context: Context) : AutoCloseable {
    private val _battery = MutableStateFlow(BatteryInfo())
    private val _steps = MutableStateFlow(0)
    private val _hasStepSensor = MutableStateFlow(false)
    private val _stepPermission = MutableStateFlow(hasStepPermission())

    val battery: StateFlow<BatteryInfo> = _battery.asStateFlow()
    val steps: StateFlow<Int> = _steps.asStateFlow()
    val hasStepSensor: StateFlow<Boolean> = _hasStepSensor.asStateFlow()
    val stepPermission: StateFlow<Boolean> = _stepPermission.asStateFlow()

    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val stepSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private var baseline: Float? = null
    private var receiverRegistered = false
    private var stepListenerRegistered = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent?.let { readBattery(it) }
        }
    }

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
            val value = event.values.firstOrNull() ?: return
            val base = baseline ?: value.also { baseline = it }
            _steps.value = (value - base).toInt().coerceAtLeast(0)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    init {
        _hasStepSensor.value = stepSensor != null
        refreshBattery()
        registerBattery()
        if (hasStepPermission()) registerStepSensor()
    }

    fun hasStepPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun refreshBattery() {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) readBattery(intent)
    }

    fun refreshPermission() {
        _stepPermission.value = hasStepPermission()
        if (_stepPermission.value) registerStepSensor()
    }

    fun registerStepSensor() {
        if (stepSensor == null || stepListenerRegistered || !hasStepPermission()) return
        sensorManager?.registerListener(stepListener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
        stepListenerRegistered = true
    }

    private fun readBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        if (level >= 0 && scale > 0) {
            val percent = (level * 100f / scale).roundToInt().coerceIn(0, 100)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
            _battery.value = BatteryInfo(percent, charging)
        }
    }

    private fun registerBattery() {
        if (receiverRegistered) return
        ContextCompat.registerReceiver(
            context,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    override fun close() {
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(batteryReceiver) }
            receiverRegistered = false
        }
        if (stepListenerRegistered) {
            sensorManager?.unregisterListener(stepListener)
            stepListenerRegistered = false
        }
        baseline = null
    }
}
