package com.joaobueno13.nexo.ui

import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.domain.FileItem
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {
    private val root = Paths.get("raiz")
    private val photos = root.resolve("fotos")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(list: suspend (Path) -> List<FileItem>) =
        BrowserViewModel(
            object : FileRepository {
                override suspend fun list(folder: Path) = list(folder)
            },
            root,
        )

    private fun item(path: Path) = FileItem(path, path.fileName.toString(), false, 0, 0)

    @Test
    fun `entra na pasta e volta sem passar da raiz`() {
        val vm = viewModel { listOf(item(it.resolve("a"))) }

        vm.open(photos)
        assertEquals(photos, vm.state.value.folder)
        assertFalse(vm.state.value.isRoot)
        assertEquals(FolderContent.Loaded(listOf(item(photos.resolve("a")))), vm.state.value.content)

        vm.goUp()
        vm.goUp()
        assertEquals(root, vm.state.value.folder)
        assertTrue(vm.state.value.isRoot)
    }

    @Test
    fun `traduz os erros de leitura`() {
        val cases = mapOf(
            AccessDeniedException("x") to FolderError.ACCESS_DENIED,
            NoSuchFileException("x") to FolderError.NOT_FOUND,
            IOException("x") to FolderError.OTHER,
        )
        for ((exception, expected) in cases) {
            val vm = viewModel { throw exception }
            vm.refresh()
            assertEquals(FolderContent.Failed(expected), vm.state.value.content)
        }
    }

    @Test
    fun `leitura lenta da pasta anterior nao substitui a atual`() {
        val slow = CompletableDeferred<List<FileItem>>()
        val vm = viewModel { if (it == photos) slow.await() else emptyList() }

        vm.open(photos)
        assertEquals(FolderContent.Loading, vm.state.value.content)
        vm.goUp()
        slow.complete(listOf(item(photos.resolve("a"))))

        assertEquals(root, vm.state.value.folder)
        assertEquals(FolderContent.Loaded(emptyList()), vm.state.value.content)
    }
}
