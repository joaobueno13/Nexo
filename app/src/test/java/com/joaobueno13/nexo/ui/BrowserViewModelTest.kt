package com.joaobueno13.nexo.ui

import com.joaobueno13.nexo.data.ArchiveRepository
import com.joaobueno13.nexo.data.FileRepository
import com.joaobueno13.nexo.data.MediaRepository
import com.joaobueno13.nexo.data.OptionsRepository
import com.joaobueno13.nexo.data.TransferRepository
import com.joaobueno13.nexo.data.TrashRepository
import com.joaobueno13.nexo.domain.ArchiveInfo
import com.joaobueno13.nexo.domain.Conflict
import com.joaobueno13.nexo.domain.ConflictChoice
import com.joaobueno13.nexo.domain.FailureReason
import com.joaobueno13.nexo.domain.FileItem
import com.joaobueno13.nexo.domain.FileKind
import com.joaobueno13.nexo.domain.ListOptions
import com.joaobueno13.nexo.domain.Operation
import com.joaobueno13.nexo.domain.SortKey
import com.joaobueno13.nexo.domain.Rename
import com.joaobueno13.nexo.domain.Space
import com.joaobueno13.nexo.domain.Totals
import com.joaobueno13.nexo.domain.TrashItem
import com.joaobueno13.nexo.domain.TrashResult
import com.joaobueno13.nexo.domain.Volume
import com.joaobueno13.nexo.operations.OperationControl
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {
    private val internal = Volume(Paths.get("interno"), "Interno")
    private val card = Volume(Paths.get("cartao"), "Cartão")
    private val root = internal.root
    private val photos = root.resolve("fotos")
    private val camera = photos.resolve("camera")

    private val listed = mutableListOf<Path>()
    private val changes = mutableListOf<String>()
    private var changeError: IOException? = null
    private val trash = FakeTrash()
    private var conflicting = emptySet<Path>()
    private val queued = mutableListOf<Operation>()
    private var archiveInfo: ArchiveInfo? = null
    private var savedOptions = ListOptions()
    private var indexReads = 0
    private var spaces = emptyMap<Path, Space>()
    private var totals: Flow<Totals> = emptyFlow()
    private var found: Flow<List<FileItem>> = emptyFlow()

    private fun change(description: String) {
        changeError?.let { throw it }
        changes.add(description)
    }

    private class FakeTrash : TrashRepository {
        var failing = emptySet<Path>()
        val restored = mutableListOf<Path>()

        override suspend fun trash(paths: List<Path>, volumeRoot: Path): TrashResult {
            val (failed, moved) = paths.partition { it in failing }
            return TrashResult(moved.map { TrashItem(it, it, it, false, 0, 0) }, failed)
        }
        override suspend fun list(volumeRoots: List<Path>) = emptyList<TrashItem>()
        override suspend fun restore(item: TrashItem, keepBoth: Boolean) {
            if (item.origin in failing) throw IOException("x")
            restored.add(item.origin)
        }
        override suspend fun delete(item: TrashItem, checkStopped: () -> Unit) = Unit
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(
        removable: suspend () -> List<Volume> = { emptyList() },
        list: suspend (Path) -> List<FileItem> = { listOf(item(it.resolve("a"))) },
    ) = BrowserViewModel(
        object : FileRepository {
            override suspend fun list(folder: Path, options: ListOptions): List<FileItem> {
                listed += listOf(folder)
                return list(folder)
            }
            override fun search(folder: Path, text: String, options: ListOptions) = found
            override suspend fun space(root: Path) = spaces[root]
            override fun measure(items: List<FileItem>) = totals
            override suspend fun createFolder(parent: Path, name: String) = change("pasta $name")
            override suspend fun createFile(parent: Path, name: String) = change("arquivo $name")
            override suspend fun rename(path: Path, newName: String) = change("${path.fileName} > $newName")
        },
        trash,
        object : TransferRepository {
            override suspend fun findConflicts(sources: List<Path>, targetFolder: Path) =
                sources.filter { it in conflicting }.map { Conflict(item(it), item(targetFolder.resolve(it.fileName))) }
            override suspend fun transfer(request: Operation.Transfer, control: OperationControl) = error("na fila")
        },
        object : ArchiveRepository {
            override suspend fun inspect(archive: Path) = archiveInfo ?: throw IOException("x")
            override suspend fun acceptsPassword(archive: Path, password: String) = password == "certa"
            override suspend fun compress(request: Operation.Compress, control: OperationControl) = error("na fila")
            override suspend fun extract(request: Operation.Extract, control: OperationControl) = error("na fila")
        },
        object : OptionsRepository {
            override suspend fun load() = savedOptions
            override suspend fun save(options: ListOptions) {
                savedOptions = options
            }
        },
        object : MediaRepository {
            override suspend fun list(kind: FileKind): List<FileItem> {
                indexReads++
                return listOf(item(camera.resolve("$kind")))
            }
        },
        { queued.add(it) },
        internal,
        removable,
    )

    private fun item(path: Path) = FileItem(path, path.fileName.toString(), false, 0, 0)

    private val BrowserViewModel.active get() = state.value.active

    @Test
    fun `espaco so e lido ao abrir o menu e some se o cartao for removido`() {
        var removable = listOf(card)
        val vm = viewModel(removable = { removable })
        spaces = mapOf(root to Space(1, 2), card.root to Space(3, 4))
        vm.refresh()
        assertTrue(vm.state.value.spaces.isEmpty())
        vm.loadSpaces()
        assertEquals(spaces, vm.state.value.spaces)
        spaces = mapOf(root to Space(1, 2))
        vm.loadSpaces()
        assertEquals(spaces, vm.state.value.spaces)
        removable = emptyList()
        vm.loadSpaces()
        assertEquals(listOf(internal), vm.state.value.volumes)
    }

    @Test
    fun `voltar segue o historico e nao a hierarquia`() {
        val vm = viewModel()
        vm.open(camera)
        vm.open(photos)
        assertEquals(FolderContent.Loaded(listOf(item(photos.resolve("a")))), vm.active.content)

        vm.goBack()
        assertEquals(camera, vm.active.folder)
        vm.goBack()
        vm.goBack()
        assertEquals(root, vm.active.folder)
        assertTrue(vm.active.history.isEmpty())
    }

    @Test
    fun `voltar recupera a rolagem da visita`() {
        val vm = viewModel()
        val first = vm.active.visit
        vm.open(photos)
        vm.goBack()
        assertSame(first, vm.active.visit)
    }

    @Test
    fun `abrir a pasta atual nao cria historico`() {
        val vm = viewModel()
        vm.open(root)
        assertTrue(vm.active.history.isEmpty())
    }

    @Test
    fun `abas sao independentes e so a visivel le arquivos`() {
        val vm = viewModel()
        vm.open(photos)
        assertEquals(listOf(photos), listed)

        vm.selectTab(1)
        assertEquals(root, vm.active.folder)
        assertTrue(vm.active.history.isEmpty())
        vm.open(camera)

        vm.selectTab(0)
        assertEquals(photos, vm.active.folder)
        assertEquals(1, vm.active.history.size)
        assertEquals(listOf(photos, root, camera, photos), listed)
    }

    @Test
    fun `leitura lenta de uma aba nao aparece na outra`() {
        val slow = CompletableDeferred<List<FileItem>>()
        val vm = viewModel { if (it == photos) slow.await() else emptyList() }
        vm.open(photos)
        assertEquals(FolderContent.Loading, vm.active.content)

        vm.selectTab(1)
        slow.complete(listOf(item(photos.resolve("a"))))
        assertEquals(FolderContent.Loaded(emptyList()), vm.active.content)

        vm.selectTab(0)
        assertEquals(FolderContent.Loaded(listOf(item(photos.resolve("a")))), vm.active.content)
    }

    @Test
    fun `cartao removido avisa e permite voltar`() {
        var volumes = listOf(card)
        val vm = viewModel(removable = { volumes })
        vm.refresh()
        assertEquals(listOf(internal, card), vm.state.value.volumes)
        vm.open(card.root)

        volumes = emptyList()
        vm.refresh()
        assertEquals(FolderContent.Failed(FolderError.VOLUME_REMOVED), vm.active.content)

        vm.goBack()
        assertTrue(vm.active.content is FolderContent.Loaded)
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
            assertEquals(FolderContent.Failed(expected), vm.active.content)
        }
    }

    private val a = root.resolve("a")
    private val b = root.resolve("b")

    @Test
    fun `selecao e por aba e voltar a cancela antes do historico`() {
        val vm = viewModel { listOf(item(it.resolve("a"))) }
        vm.open(photos)
        vm.toggleSelection(photos.resolve("a"))
        vm.selectTab(1)
        assertTrue(vm.active.selection.isEmpty())
        vm.selectTab(0)
        assertEquals(setOf(photos.resolve("a")), vm.active.selection)

        vm.goBack()
        assertTrue(vm.active.selection.isEmpty())
        assertEquals(photos, vm.active.folder)
    }

    @Test
    fun `item que sumiu sai da selecao`() {
        var items = listOf(item(a), item(b))
        val vm = viewModel { items }
        vm.refresh()
        vm.toggleSelection(a)
        vm.toggleSelection(b)
        items = listOf(item(b))
        vm.refresh()
        assertEquals(setOf(b), vm.active.selection)
    }

    @Test
    fun `nome invalido nao chega ao repositorio e erros mantem o dialogo`() {
        val vm = viewModel()
        vm.askNewName(isFolder = true)
        vm.confirmName("a/b")
        assertEquals(NameError.INVALID, vm.state.value.nameDialog?.error)
        assertTrue(changes.isEmpty())

        changeError = FileAlreadyExistsException("x")
        vm.confirmName("nova")
        assertEquals(NameError.EXISTS, vm.state.value.nameDialog?.error)

        changeError = null
        vm.confirmName(" nova ")
        assertEquals(listOf("pasta nova"), changes)
        assertNull(vm.state.value.nameDialog)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `renomeia o unico item selecionado`() {
        val vm = viewModel { listOf(item(a), item(b)) }
        vm.refresh()
        vm.toggleSelection(a)
        vm.askRename()
        vm.confirmName("c")
        assertEquals(listOf("a > c"), changes)
    }

    @Test
    fun `excluir informa falhas e desfazer restaura so o que foi movido`() {
        val vm = viewModel { listOf(item(a), item(b)) }
        vm.refresh()
        vm.toggleSelection(a)
        vm.toggleSelection(b)
        trash.failing = setOf(b)
        vm.trashSelection()
        assertEquals(listOf("b"), vm.state.value.report?.failed)

        vm.undoTrash()
        assertEquals(listOf(a), trash.restored)
        assertNull(vm.state.value.report)
    }

    @Test
    fun `nao renomeia pasta do sistema`() {
        val android = root.resolve("Android")
        val vm = viewModel { listOf(item(android)) }
        vm.refresh()
        vm.toggleSelection(android)
        vm.askRename()
        assertNull(vm.state.value.nameDialog)
        assertEquals(listOf("Android"), vm.state.value.report?.failed)
    }

    @Test
    fun `varios itens abrem o lote e a confirmacao vai para a fila`() {
        val vm = viewModel { listOf(item(a), item(b)) }
        vm.refresh()
        vm.selectAll()
        vm.askRename()
        assertEquals(BatchRename(listOf(item(a), item(b)), listOf("a", "b")), vm.state.value.batch)
        val renames = listOf(Rename(a, "x"))
        vm.confirmBatchRename(renames)
        assertEquals(listOf<Operation>(Operation.RenameAll(renames)), queued)
        assertNull(vm.state.value.batch)
        assertTrue(vm.active.selection.isEmpty())
    }

    @Test
    fun `lote com pasta do sistema e recusado`() {
        val android = root.resolve("Android")
        val vm = viewModel { listOf(item(android), item(a)) }
        vm.refresh()
        vm.selectAll()
        vm.askRename()
        assertNull(vm.state.value.batch)
        assertEquals(listOf("Android"), vm.state.value.report?.failed)
    }

    @Test
    fun `fechar as propriedades cancela a soma`() {
        var cancelled = false
        totals = flow {
            emit(Totals(files = 2))
            try {
                CompletableDeferred<Unit>().await()
            } finally {
                cancelled = true
            }
        }
        val vm = viewModel()
        vm.refresh()
        vm.selectAll()
        vm.showProperties()
        assertEquals(2, vm.state.value.properties?.totals?.files)
        assertEquals(true, vm.state.value.properties?.counting)
        vm.dismissProperties()
        assertTrue(cancelled)

        totals = flowOf(Totals(files = 3))
        vm.showProperties()
        assertEquals(false, vm.state.value.properties?.counting)
    }

    private fun copied(vararg paths: Path): BrowserViewModel {
        val vm = viewModel { folder -> if (folder == root) paths.map(::item) else emptyList() }
        vm.refresh()
        paths.forEach(vm::toggleSelection)
        vm.copySelection(move = true)
        vm.open(photos)
        return vm
    }

    @Test
    fun `cola na pasta aberta sem perguntar se nao ha conflito`() {
        val vm = copied(a, b)
        vm.paste()
        val operation = queued.single() as Operation.Transfer
        assertEquals(listOf(a, b), operation.sources)
        assertEquals(photos, operation.targetFolder)
        assertTrue(operation.move)
        assertNull(vm.state.value.clipboard)
    }

    @Test
    fun `so comeca depois de decidir todos os conflitos`() {
        val c = root.resolve("c")
        conflicting = setOf(a, b, c)
        val vm = copied(a, b, c)
        vm.paste()
        assertEquals(3, vm.state.value.conflict?.remaining)
        vm.resolveConflict(ConflictChoice.REPLACE, toAll = false)
        assertTrue(queued.isEmpty())
        vm.resolveConflict(ConflictChoice.SKIP, toAll = true)
        assertEquals(
            mapOf(a to ConflictChoice.REPLACE, b to ConflictChoice.SKIP, c to ConflictChoice.SKIP),
            (queued.single() as Operation.Transfer).choices,
        )
        assertNull(vm.state.value.conflict)
    }

    @Test
    fun `cancelar nos conflitos nao inicia nada`() {
        conflicting = setOf(a)
        val vm = copied(a)
        vm.paste()
        vm.cancelConflicts()
        assertTrue(queued.isEmpty())
        assertEquals(listOf(a), vm.state.value.clipboard?.paths)
    }

    @Test
    fun `compactar completa a extensao e recusa nome existente`() {
        val vm = viewModel { listOf(item(it.resolve("a.txt")), item(it.resolve("Fotos.zip"))) }
        vm.refresh()
        vm.toggleSelection(root.resolve("a.txt"))
        vm.askCompress()
        assertEquals("a", (vm.state.value.nameDialog?.request as NameRequest.Compress).suggestion)

        vm.confirmName("fotos")
        assertEquals(NameError.EXISTS, vm.state.value.nameDialog?.error)
        vm.confirmName("")
        assertEquals(NameError.INVALID, vm.state.value.nameDialog?.error)
        assertTrue(queued.isEmpty())

        vm.confirmName("novo", "segredo")
        vm.toggleSelection(root.resolve("a.txt"))
        vm.askCompress()
        vm.confirmName("fotos", archiveExtension = ".tar.gz")
        val sources = listOf(root.resolve("a.txt"))
        assertEquals(
            listOf(
                Operation.Compress(sources, root.resolve("novo.zip"), "segredo"),
                Operation.Compress(sources, root.resolve("fotos.tar.gz"), null),
            ),
            queued,
        )
        assertNull(vm.state.value.nameDialog)
        assertTrue(vm.active.selection.isEmpty())
    }

    @Test
    fun `zip com senha so entra na fila com a senha certa`() {
        val vm = viewModel()
        val zip = item(root.resolve("a.zip"))
        archiveInfo = ArchiveInfo(contents = null, encrypted = true)
        vm.openArchive(zip)
        vm.confirmExtract("errada")
        assertEquals(FailureReason.WRONG_PASSWORD, vm.state.value.extract?.error)
        assertTrue(queued.isEmpty())
        vm.confirmExtract("certa")
        assertEquals(listOf<Operation>(Operation.Extract(zip.path, "certa")), queued)
        assertNull(vm.state.value.extract)
    }

    @Test
    fun `zip ilegivel informa e nao extrai`() {
        val vm = viewModel()
        vm.openArchive(item(root.resolve("a.zip")))
        assertEquals(FailureReason.OTHER, vm.state.value.extract?.error)
        vm.confirmExtract("")
        assertTrue(queued.isEmpty())
    }

    @Test
    fun `opcoes salvas valem ao abrir e a mudanca vale para as duas abas`() {
        savedOptions = ListOptions(SortKey.DATE)
        val vm = viewModel { listOf(item(a), item(b)) }
        vm.refresh()
        assertEquals(SortKey.DATE, vm.state.value.options?.sortKey)

        val before = vm.state.value.tabs.map { it.visit }
        val byName = ListOptions(SortKey.NAME, descending = true)
        vm.changeOptions(byName)
        assertEquals(byName, savedOptions)
        val sorted = runBlocking { vm.state.first { it.active.content is FolderContent.Loaded } }
        assertEquals(FolderContent.Loaded(listOf(item(b), item(a))), sorted.active.content)
        assertEquals("reordenar não relê a pasta", 1, listed.size)
        vm.state.value.tabs.zip(before).forEach { (tab, old) -> assertTrue(tab.visit !== old) }

        vm.changeOptions(byName.copy(showHidden = true))
        assertEquals(2, listed.size)
    }

    @Test
    fun `filtro esconde sem reler, mantem as pastas e so seleciona o que aparece`() {
        val folder = item(root.resolve("sub")).copy(isDirectory = true)
        val photo = item(root.resolve("a.jpg"))
        val vm = viewModel { listOf(folder, photo, item(root.resolve("b.pdf"))) }
        fun shown() = runBlocking { vm.state.first { it.active.content is FolderContent.Loaded } }
            .let { (it.active.content as FolderContent.Loaded).items }
        vm.refresh()
        shown()
        vm.setFilter(FileKind.IMAGE)
        assertEquals(listOf(folder, photo), shown())
        assertEquals(1, listed.size)
        vm.selectAll()
        assertEquals(setOf(folder.path, photo.path), vm.active.selection)

        vm.open(folder.path)
        assertEquals("continua na subpasta", listOf(folder, photo), shown())
        vm.setFilter(null)
        assertEquals(3, shown().size)
    }

    @Test
    fun `mudar para grade nao rele nem perde a rolagem`() {
        val vm = viewModel()
        vm.refresh()
        val before = runBlocking { vm.state.first { it.active.content is FolderContent.Loaded } }.active
        vm.changeOptions(ListOptions(grid = true))
        assertEquals(ListOptions(grid = true), savedOptions)
        assertSame(before, vm.active)
        assertEquals(1, listed.size)
    }

    @Test
    fun `colecao le o indice so quando aberta e fecha ao voltar ou abrir pasta`() {
        val vm = viewModel()
        vm.open(photos)
        vm.refresh()
        assertEquals(0, indexReads)

        vm.openCollection(FileKind.VIDEO)
        val video = item(camera.resolve("VIDEO"))
        assertEquals(MediaCollection(FileKind.VIDEO, FolderContent.Loaded(listOf(video))), vm.state.value.collection)
        vm.goBack()
        assertNull(vm.state.value.collection)
        assertEquals(photos, vm.active.folder)

        vm.openCollection(FileKind.VIDEO)
        vm.open(photos)
        assertNull("mesmo que a pasta já seja a atual", vm.state.value.collection)

        vm.openCollection(FileKind.VIDEO)
        vm.showInFolder(video)
        assertNull(vm.state.value.collection)
        assertEquals(camera, vm.active.folder)
        vm.refresh()
        assertEquals(3, indexReads)
    }

    @Test
    fun `busca junta os resultados e voltar a fecha sem mudar de pasta`() {
        found = flowOf(listOf(item(a)), emptyList(), listOf(item(camera)))
        val vm = viewModel()
        vm.open(photos)
        vm.openSearch()
        vm.search("  ")
        assertEquals(SearchStatus.NOT_STARTED, vm.state.value.search?.status)
        vm.search(" a ")
        assertEquals(
            Search(photos, "a", listOf(item(a), item(camera)), SearchStatus.FINISHED),
            vm.state.value.search,
        )
        vm.goBack()
        assertNull(vm.state.value.search)
        assertEquals(photos, vm.active.folder)
    }

    @Test
    fun `parar ou fechar a busca cancela a leitura e mantem o que achou`() {
        var cancelled = 0
        found = flow {
            emit(listOf(item(a)))
            try {
                CompletableDeferred<Unit>().await()
            } finally {
                cancelled++
            }
        }
        val vm = viewModel()
        vm.refresh()
        vm.openSearch()
        vm.search("a")
        assertEquals(SearchStatus.RUNNING, vm.state.value.search?.status)
        vm.stopSearch()
        assertEquals(1, cancelled)
        assertEquals(SearchStatus.STOPPED, vm.state.value.search?.status)
        assertEquals(listOf(item(a)), vm.state.value.search?.items)

        vm.search("b")
        vm.closeSearch()
        assertEquals(2, cancelled)
        assertNull(vm.state.value.search)
    }

    @Test
    fun `busca informa pasta ilegivel`() {
        found = flow { throw AccessDeniedException("x") }
        val vm = viewModel()
        vm.refresh()
        vm.openSearch()
        vm.search("a")
        assertEquals(FolderError.ACCESS_DENIED, vm.state.value.search?.error)
    }

    @Test
    fun `mostrar na pasta abre a pasta com o item visivel e selecionado`() {
        val names = List(50) { photos.resolve("f$it") }
        val vm = viewModel { folder -> if (folder == photos) names.map(::item) else emptyList() }
        vm.refresh()
        vm.openSearch()
        vm.showInFolder(item(names[30]))
        assertNull(vm.state.value.search)
        assertEquals(photos, vm.active.folder)
        assertEquals(setOf(names[30]), vm.active.selection)
        assertEquals(30, vm.active.visit.scroll.firstVisibleItemIndex)

        vm.clearSelection()
        vm.goBack()
        assertEquals(root, vm.active.folder)
    }
}
