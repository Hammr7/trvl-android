package com.trvl.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTest {
    @Test fun `a box with a tablet's Android and no touchscreen is a TV`() {
        assertTrue(looksLikeTv(tvMode = false, tvFeature = false, computerOrCar = false, touchscreen = false))
    }

    @Test fun `what says it is a TV is one, whatever is plugged in`() {
        assertTrue(looksLikeTv(tvMode = true, tvFeature = false, computerOrCar = false, touchscreen = true))
        assertTrue(looksLikeTv(tvMode = false, tvFeature = true, computerOrCar = false, touchscreen = true))
    }

    @Test fun `phones, tablets, computers and cars are not`() {
        assertFalse(looksLikeTv(tvMode = false, tvFeature = false, computerOrCar = false, touchscreen = true))
        assertFalse(looksLikeTv(tvMode = false, tvFeature = false, computerOrCar = true, touchscreen = false))
    }
}
