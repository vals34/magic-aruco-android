package com.vals34.magic.device

import android.content.Intent
import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PR v0.8 fiabilité — relecture : la batterie est relue (plus de valeur figée). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceChecksTest {
    private fun intent(level: Int, scale: Int, status: Int, plugged: Int = 0) =
        Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, level)
            .putExtra(BatteryManager.EXTRA_SCALE, scale)
            .putExtra(BatteryManager.EXTRA_STATUS, status)
            .putExtra(BatteryManager.EXTRA_PLUGGED, plugged)

    @Test
    fun batteryPercentAndChargingAreParsed() {
        assertEquals(80 to true, DeviceChecks.batteryFrom(intent(80, 100, BatteryManager.BATTERY_STATUS_CHARGING)))
        assertEquals(10 to false, DeviceChecks.batteryFrom(intent(10, 100, BatteryManager.BATTERY_STATUS_DISCHARGING)))
        assertEquals(50 to true, DeviceChecks.batteryFrom(intent(50, 100, BatteryManager.BATTERY_STATUS_FULL)))
        assertEquals(42 to true, DeviceChecks.batteryFrom(intent(42, 100, BatteryManager.BATTERY_STATUS_DISCHARGING, plugged = 2)))
        assertEquals(0 to false, DeviceChecks.batteryFrom(null))
    }
}
