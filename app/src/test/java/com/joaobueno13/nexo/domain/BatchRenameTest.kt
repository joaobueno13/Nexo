package com.joaobueno13.nexo.domain

import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchRenameTest {
    private fun plan(names: List<String>, rule: RenameRule, others: List<String> = emptyList()): RenamePlan {
        val items = names.map { FileItem(Paths.get(it), it, isDirectory = it.startsWith("pasta"), 0, 0) }
        return planRename(items, names + others, rule)
    }

    private fun RenamePlan.names() = lines.map { it.newName }

    private fun RenamePlan.problems() = lines.map { it.problem }

    @Test
    fun `numera na ordem e mantem as extensoes`() {
        val plan = plan(listOf("b.JPG", "a.tar.gz", "sem", ".oculto", "pasta v1.2"), RenameRule.Number("Viagem"))
        assertEquals(
            listOf("Viagem 001.JPG", "Viagem 002.tar.gz", "Viagem 003", "Viagem 004", "Viagem 005"),
            plan.names(),
        )
        assertTrue(plan.isReady)
        assertEquals(listOf("001.txt"), plan(listOf("a.txt"), RenameRule.Number("")).names())
        assertEquals("x 1000.txt", plan(List(1000) { "a$it.txt" }, RenameRule.Number("x")).names().last())
        assertEquals("x 0001.txt", plan(List(1000) { "a$it.txt" }, RenameRule.Number("x")).names().first())
    }

    @Test
    fun `troca e acrescenta so antes da extensao`() {
        val replaced = plan(listOf("txt a.txt", "outro.txt"), RenameRule.Replace("txt", "nota"))
        assertEquals(listOf("nota a.txt", "outro.txt"), replaced.names())
        assertEquals(listOf(Rename(Paths.get("txt a.txt"), "nota a.txt")), replaced.renames)
        assertEquals(listOf("x-a-y.txt"), plan(listOf("a.txt"), RenameRule.Affix("x-", "-y")).names())
    }

    @Test
    fun `sem mudanca nao ha o que confirmar`() {
        assertFalse(plan(listOf("a.txt"), RenameRule.Replace("", "x")).isReady)
        assertFalse(plan(listOf("a.txt"), RenameRule.Affix("", "")).isReady)
    }

    @Test
    fun `bloqueia nomes invalidos repetidos ou ocupados`() {
        assertEquals(listOf(RenameProblem.INVALID), plan(listOf("a.txt"), RenameRule.Affix("x/", "")).problems())
        assertEquals(
            listOf(RenameProblem.DUPLICATE, RenameProblem.DUPLICATE),
            plan(listOf("ax.txt", "Axx.txt"), RenameRule.Replace("x", "")).problems(),
        )
        assertEquals(
            "o que não muda também ocupa o nome",
            listOf(null, RenameProblem.EXISTS),
            plan(listOf("a.txt", "ax.txt"), RenameRule.Replace("x", "")).problems(),
        )
        val occupied = plan(listOf("a.txt"), RenameRule.Affix("x", ""), others = listOf("XA.txt"))
        assertEquals(listOf(RenameProblem.EXISTS), occupied.problems())
        assertFalse(occupied.isReady)
    }

    @Test
    fun `quem ocupa o nome sai antes`() {
        val names = listOf("n 003.txt", "n 001.txt", "n 002.txt", "z.txt")
        // 003 vira 001, 001 vira 002 e 002 vira 003: um círculo.
        val circle = plan(names, RenameRule.Number("n"))
        assertEquals(listOf(RenameProblem.SWAP, RenameProblem.SWAP, RenameProblem.SWAP, null), circle.problems())
        assertFalse(circle.isReady)

        val chain = plan(listOf("a.txt", "n 001.txt", "n 002.txt"), RenameRule.Number("n"))
        assertTrue(chain.isReady)
        val taken = mutableSetOf("a.txt", "n 001.txt", "n 002.txt")
        for (rename in chain.renames) {
            taken.remove(rename.path.toString())
            assertTrue(rename.newName, taken.add(rename.newName))
        }
        assertEquals(setOf("n 001.txt", "n 002.txt", "n 003.txt"), taken)
    }

    @Test
    fun `trocar so maiusculas e permitido`() {
        assertTrue(plan(listOf("foto.txt"), RenameRule.Replace("f", "F")).isReady)
    }
}
