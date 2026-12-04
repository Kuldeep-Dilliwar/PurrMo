package com.example

import com.example.engine.GpuThermalMode
import com.example.engine.RenderEngineMode
import com.example.engine.ThermalPacingPolicy
import com.example.engine.ThermalSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderEngineAndThermalTest {

    @Test
    fun renderEngineMode_defaultsToHybridAndRoundTripsStorageKeys() {
        assertEquals(RenderEngineMode.HYBRID_CPU_GPU, RenderEngineMode.fromStorageKey(null))
        assertEquals(RenderEngineMode.HYBRID_CPU_GPU, RenderEngineMode.fromStorageKey(""))
        assertEquals(RenderEngineMode.HYBRID_CPU_GPU, RenderEngineMode.fromStorageKey("UNKNOWN"))
        assertEquals(
            RenderEngineMode.HYBRID_CPU_GPU,
            RenderEngineMode.fromStorageKey(RenderEngineMode.HYBRID_CPU_GPU.name),
        )
        assertEquals(
            RenderEngineMode.ZERO_COPY_GPU,
            RenderEngineMode.fromStorageKey(RenderEngineMode.ZERO_COPY_GPU.name),
        )
    }

    @Test
    fun gpuThermalMode_defaultsToSmartThermalAndRoundTripsStorageKeys() {
        assertEquals(GpuThermalMode.SMART_THERMAL, GpuThermalMode.fromStorageKey(null))
        assertEquals(GpuThermalMode.SMART_THERMAL, GpuThermalMode.fromStorageKey("BOGUS"))
        assertEquals(
            GpuThermalMode.SMART_THERMAL,
            GpuThermalMode.fromStorageKey(GpuThermalMode.SMART_THERMAL.name),
        )
        assertEquals(
            GpuThermalMode.UNCAPPED,
            GpuThermalMode.fromStorageKey(GpuThermalMode.UNCAPPED.name),
        )
    }

    @Test
    fun thermalPolicy_mapsPowerManagerStatusesAndBatteryTemperatures() {
        assertEquals(ThermalSeverity.COOL, ThermalPacingPolicy.fromPowerManagerStatus(-1))
        assertEquals(ThermalSeverity.COOL, ThermalPacingPolicy.fromPowerManagerStatus(0))
        assertEquals(ThermalSeverity.WARM, ThermalPacingPolicy.fromPowerManagerStatus(1))
        assertEquals(ThermalSeverity.HOT, ThermalPacingPolicy.fromPowerManagerStatus(2))
        assertEquals(ThermalSeverity.VERY_HOT, ThermalPacingPolicy.fromPowerManagerStatus(3))
        assertEquals(ThermalSeverity.VERY_HOT, ThermalPacingPolicy.fromPowerManagerStatus(5))

        assertEquals(ThermalSeverity.COOL, ThermalPacingPolicy.fromBatteryTempTenthsC(320))
        assertEquals(ThermalSeverity.COOL, ThermalPacingPolicy.fromBatteryTempTenthsC(369))
        assertEquals(ThermalSeverity.WARM, ThermalPacingPolicy.fromBatteryTempTenthsC(370))
        assertEquals(ThermalSeverity.WARM, ThermalPacingPolicy.fromBatteryTempTenthsC(394))
        assertEquals(ThermalSeverity.HOT, ThermalPacingPolicy.fromBatteryTempTenthsC(395))
        assertEquals(ThermalSeverity.HOT, ThermalPacingPolicy.fromBatteryTempTenthsC(419))
        assertEquals(ThermalSeverity.VERY_HOT, ThermalPacingPolicy.fromBatteryTempTenthsC(420))
        assertEquals(ThermalSeverity.VERY_HOT, ThermalPacingPolicy.fromBatteryTempTenthsC(465))
    }

    @Test
    fun thermalPolicy_uncappedAlwaysReturnsZeroDelayAcrossAllSeverities() {
        for (severity in ThermalSeverity.entries) {
            for (frame in listOf(0, 1, 4, 8, 100)) {
                assertEquals(
                    "Uncapped mode must never add pacing delay",
                    0L,
                    ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.UNCAPPED, severity, frame),
                )
            }
            assertFalse(ThermalPacingPolicy.isActivelyCooling(GpuThermalMode.UNCAPPED, severity))
        }
    }

    @Test
    fun thermalPolicy_smartThermalScalesBreatherGentlyWithDeviceHeat() {
        // Cool: gentle 2ms breather only every 4th positive source frame
        assertEquals(0L, ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.COOL, 0))
        assertEquals(0L, ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.COOL, 1))
        assertEquals(2L, ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.COOL, 4))
        assertEquals(2L, ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.COOL, 8))

        // Warm -> Hot -> Very Hot scale monotonically
        val warmMs = ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.WARM, 3)
        val hotMs = ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.HOT, 3)
        val veryHotMs = ThermalPacingPolicy.computeBreatherMs(GpuThermalMode.SMART_THERMAL, ThermalSeverity.VERY_HOT, 3)
        assertEquals(8L, warmMs)
        assertEquals(22L, hotMs)
        assertEquals(48L, veryHotMs)
        assertTrue(warmMs < hotMs && hotMs < veryHotMs)

        // Cooling UI indicator activates only for HOT and VERY_HOT in SMART_THERMAL
        assertFalse(ThermalPacingPolicy.isActivelyCooling(GpuThermalMode.SMART_THERMAL, ThermalSeverity.COOL))
        assertFalse(ThermalPacingPolicy.isActivelyCooling(GpuThermalMode.SMART_THERMAL, ThermalSeverity.WARM))
        assertTrue(ThermalPacingPolicy.isActivelyCooling(GpuThermalMode.SMART_THERMAL, ThermalSeverity.HOT))
        assertTrue(ThermalPacingPolicy.isActivelyCooling(GpuThermalMode.SMART_THERMAL, ThermalSeverity.VERY_HOT))
    }
}
