package com.joaobueno13.nexo.medicao

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

internal const val APP = "com.joaobueno13.nexo"
private const val NAME = "00-nexo-medicao"
private const val FOLDER = "/sdcard/$NAME"
private const val WAIT = 10_000L

internal fun UiDevice.prepare(files: Int) {
    executeShellCommand("appops set --uid $APP MANAGE_EXTERNAL_STORAGE allow")
    executeShellCommand("mkdir -p $FOLDER")
    (1..files).chunked(200).forEach { part ->
        executeShellCommand("touch " + part.joinToString(" ") { "$FOLDER/arquivo-%05d.dat".format(it) })
    }
    executeShellCommand("touch $FOLDER/aaa.txt")
}

internal fun UiDevice.cleanUp() {
    executeShellCommand("rm -r $FOLDER")
}

internal fun MacrobenchmarkScope.start() {
    pressHome()
    startActivityAndWait()
    device.wait(Until.hasObject(By.text(NAME)), WAIT)
}

internal fun MacrobenchmarkScope.openAndCloseMenu() {
    device.findObject(By.desc("Abrir menu")).click()
    check(device.wait(Until.hasObject(By.text("Lixeira")), WAIT)) { "O menu não abriu" }
    device.pressBack()
    check(device.wait(Until.gone(By.text("Lixeira")), WAIT)) { "O menu não fechou" }
}

internal fun MacrobenchmarkScope.openFolder() {
    device.findObject(By.text(NAME)).click()
    check(device.wait(Until.hasObject(By.text("aaa.txt")), WAIT)) { "A pasta não abriu" }
}

internal fun MacrobenchmarkScope.scroll() {
    val list = device.findObjects(By.scrollable(true).hasDescendant(By.text("aaa.txt"))).last() // A primeira é a área das abas.
    list.setGestureMargin(device.displayWidth / 5)
    repeat(3) { list.fling(Direction.DOWN) }
    device.waitForIdle()
}
