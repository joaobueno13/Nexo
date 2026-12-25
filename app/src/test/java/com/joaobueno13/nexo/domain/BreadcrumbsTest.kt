package com.joaobueno13.nexo.domain

import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Test

class BreadcrumbsTest {
    private val internal = Volume(Paths.get("/storage/emulated/0"), "Interno")
    private val card = Volume(Paths.get("/storage/1234-ABCD"), "Cartão")
    private val volumes = listOf(internal, card)

    @Test
    fun `raiz do volume tem um so trecho`() =
        assertEquals(listOf(Crumb("Interno", internal.root)), breadcrumbs(internal.root, volumes))

    @Test
    fun `cada trecho aponta para a sua pasta`() {
        val dcim = card.root.resolve("DCIM")
        val camera = dcim.resolve("Camera")
        assertEquals(
            listOf(Crumb("Cartão", card.root), Crumb("DCIM", dcim), Crumb("Camera", camera)),
            breadcrumbs(camera, volumes),
        )
    }

    @Test
    fun `volume removido oferece o armazenamento interno`() =
        assertEquals(
            listOf(Crumb("Interno", internal.root)),
            breadcrumbs(card.root.resolve("DCIM"), listOf(internal)),
        )
}
