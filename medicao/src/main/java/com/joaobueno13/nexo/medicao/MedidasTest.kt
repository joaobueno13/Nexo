package com.joaobueno13.nexo.medicao

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Compara sem e com o Baseline Profile. */
class MedidasTest {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun prepare() = device.prepare(files = 1000)

    @After
    fun cleanUp() = device.cleanUp()

    @Test
    fun startupWithoutProfile() = startup(CompilationMode.None())

    @Test
    fun startupWithProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun scrollWithoutProfile() = scrolling(CompilationMode.None())

    @Test
    fun scrollWithProfile() = scrolling(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun startup(mode: CompilationMode) =
        rule.measureRepeated(APP, listOf(StartupTimingMetric()), mode, StartupMode.COLD, iterations = 8) { start() }

    private fun scrolling(mode: CompilationMode) = rule.measureRepeated(
        APP,
        listOf(FrameTimingMetric()),
        mode,
        iterations = 4,
        setupBlock = {
            killProcess()
            start()
        },
    ) {
        openFolder()
        scroll()
    }
}
