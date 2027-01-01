package com.joaobueno13.nexo.medicao

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** ./gradlew :app:generateReleaseBaselineProfile, com um emulador com root ou Android 13+. */
class PerfilTest {
    @get:Rule
    val rule = BaselineProfileRule()

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun prepare() = device.prepare(files = 300)

    @After
    fun cleanUp() = device.cleanUp()

    @Test
    fun generate() = rule.collect(APP) {
        start()
        openAndCloseMenu()
        openFolder()
        scroll()
    }
}
