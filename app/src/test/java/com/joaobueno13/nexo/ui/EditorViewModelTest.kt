package com.joaobueno13.nexo.ui

import com.joaobueno13.nexo.data.Draft
import com.joaobueno13.nexo.data.Refused
import com.joaobueno13.nexo.data.TextRepository
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileVersion
import com.joaobueno13.nexo.domain.TextFile
import com.joaobueno13.nexo.domain.TextFormat
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {
    private val path = Paths.get("a.txt")
    private val item = FileItem(path, "a.txt", false, 1, 1)
    private val file = TextFile("a", TextFormat(Charsets.UTF_8, false, "\n"), FileVersion(1, 1))
    private val texts = object : TextRepository {
        var content: TextFile? = file
        var refusal: FailureReason? = null
        var draft: Draft? = null
        var gate = CompletableDeferred(Unit)

        override suspend fun read(path: Path) = content ?: throw Refused(FailureReason.TOO_LARGE)
        override suspend fun save(path: Path, file: TextFile, overwrite: Boolean): FileVersion {
            gate.await()
            refusal?.let { if (!overwrite) throw Refused(it) }
            content = file
            return FileVersion(file.text.length.toLong(), 2)
        }
        override suspend fun saveDraft(draft: Draft) {
            this.draft = draft
        }
        override suspend fun loadDraft() = draft
        override suspend fun deleteDraft() {
            draft = null
        }
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun edited(text: String) = EditorViewModel(texts).apply {
        open(item)
        this.text = text
        textChanged()
    }

    @Test
    fun `salvar e sair grava e apaga o rascunho`() {
        val vm = edited("novo")
        vm.saveDraft()
        assertEquals("novo", texts.draft?.file?.text)
        vm.save(closeAfter = true)
        assertEquals("novo", texts.content?.text)
        assertNull(texts.draft)
        assertNull(vm.state.value)
    }

    @Test
    fun `falha ao salvar mantem o texto aberto e modificado`() {
        val vm = edited("novo")
        texts.refusal = FailureReason.CHANGED
        vm.save(closeAfter = true)
        assertEquals(FailureReason.CHANGED, vm.state.value?.problem)
        assertEquals(true, vm.state.value?.modified)
        assertEquals("a", texts.content?.text)

        vm.save(overwrite = true)
        assertEquals("novo", texts.content?.text)
        assertEquals(false, vm.state.value?.modified)
    }

    @Test
    fun `o que e digitado durante a gravacao continua sem salvar e nao fecha`() {
        val vm = edited("novo")
        texts.gate = CompletableDeferred()
        vm.save(closeAfter = true)
        vm.text = "novo!"
        vm.textChanged()
        texts.gate.complete(Unit)
        assertEquals("novo", texts.content?.text)
        assertEquals(true, vm.state.value?.modified)
    }

    @Test
    fun `rascunho reabre depois de o app ser encerrado e descartar o apaga`() {
        edited("novo").saveDraft()
        val vm = EditorViewModel(texts)
        assertEquals("novo", vm.text)
        assertEquals(true, vm.state.value?.modified)
        assertEquals(file.version, vm.state.value?.file?.version)
        vm.close()
        assertNull(texts.draft)
        assertNull(EditorViewModel(texts).state.value)
    }

    @Test
    fun `sem mudanca nao cria rascunho e falha ao abrir informa`() {
        EditorViewModel(texts).apply { open(item) }.saveDraft()
        assertNull(texts.draft)

        texts.content = null
        val vm = EditorViewModel(texts)
        vm.open(item)
        assertNull(vm.state.value)
        assertEquals(OpenFailure(item, FailureReason.TOO_LARGE), vm.failure.value)
    }
}
