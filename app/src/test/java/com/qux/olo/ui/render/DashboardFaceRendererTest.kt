package com.qux.olo.ui.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardFaceRendererTest {

    @Test
    fun fiveDigitStepsAndFullBatteryDoNotOverlap() {
        val bounds = faceMetricBounds(steps = 16_436, battery = 100)

        assertEquals("16.4k", formatFaceSteps(16_436))
        assertFalse(
            "steps ${bounds.stepsLeft}..${bounds.stepsRight} overlap " +
                "battery ${bounds.batteryLeft}..${bounds.batteryRight}",
            bounds.stepsRight > bounds.batteryLeft,
        )
        assertTrue("battery must stay inside the 128 px panel", bounds.batteryRight <= 126)
    }

    @Test
    fun groupedStepsAtFiveDigitsAndFullBatteryDoNotOverlap() {
        val bounds = faceMetricBounds(steps = 12_345, battery = 100)

        assertEquals("12.3k", formatFaceSteps(12_345))
        assertFalse(
            "steps ${bounds.stepsLeft}..${bounds.stepsRight} overlap " +
                "battery ${bounds.batteryLeft}..${bounds.batteryRight}",
            bounds.stepsRight > bounds.batteryLeft,
        )
    }

    @Test
    fun normalStepsKeepTheFullWidthColumn() {
        val bounds = faceMetricBounds(steps = 6_436, battery = 84)

        assertEquals("6,436", formatFaceSteps(6_436))
        assertEquals(64, bounds.stepsLeft)
        assertFalse(
            "steps ${bounds.stepsLeft}..${bounds.stepsRight} overlap " +
                "battery ${bounds.batteryLeft}..${bounds.batteryRight}",
            bounds.stepsRight > bounds.batteryLeft,
        )
    }

    @Test
    fun pathologicalStepCountStaysClearOfTheBattery() {
        val bounds = faceMetricBounds(steps = Int.MAX_VALUE, battery = 100)

        assertEquals("2147.5M", formatFaceSteps(Int.MAX_VALUE))
        assertFalse(
            "steps ${bounds.stepsLeft}..${bounds.stepsRight} overlap " +
                "battery ${bounds.batteryLeft}..${bounds.batteryRight}",
            bounds.stepsRight > bounds.batteryLeft,
        )
    }
}
