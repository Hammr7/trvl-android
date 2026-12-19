package com.trvl.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

/**
 * Walks the app's critical journeys so their classes and methods land in the profile: cold start to Home, every tab,
 * scrolling the Movies grid, a title page, Search with typing. Needs the catalog already synced on the device
 * (first launch downloads it, about a minute), otherwise the grids are empty.
 */
private const val NAV_Y = 0.94f

class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "com.trvl.app", includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        // The phone's nav bar is icon-only, so tabs are tapped by position (fractions of the screen).
        device.wait(Until.hasObject(By.pkg("com.trvl.app")), 30_000)
        device.waitForIdle()
        Thread.sleep(3_000)

        for (tab in listOf(Tab.SERIES, Tab.MY_LIST, Tab.SETTINGS, Tab.HOME)) tap(device, tab.x, NAV_Y)

        tap(device, Tab.MOVIES.x, NAV_Y)
        Thread.sleep(1_500)
        scrollGrid(device)
        // A poster in the grid: the title page.
        tap(device, 0.25f, 0.35f)
        Thread.sleep(2_000)
        device.pressBack()
        device.waitForIdle()

        // Search icon in the Home header, then type.
        tap(device, Tab.HOME.x, NAV_Y)
        tap(device, 0.936f, 0.085f)
        device.findObject(By.clazz("android.widget.EditText"))?.let {
            it.click()
            it.text = "the"
        }
        Thread.sleep(2_000)
        device.pressBack()
    }

    private enum class Tab(val x: Float) { HOME(0.249f), MOVIES(0.375f), SERIES(0.5f), MY_LIST(0.624f), SETTINGS(0.748f) }

    private fun tap(device: UiDevice, x: Float, y: Float) {
        device.click((device.displayWidth * x).toInt(), (device.displayHeight * y).toInt())
        device.waitForIdle()
        Thread.sleep(800)
    }

    private fun scrollGrid(device: UiDevice) {
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(4) {
            device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 20)
            device.waitForIdle()
        }
        repeat(2) {
            device.swipe(w / 2, h / 4, w / 2, h * 3 / 4, 20)
            device.waitForIdle()
        }
    }
}
