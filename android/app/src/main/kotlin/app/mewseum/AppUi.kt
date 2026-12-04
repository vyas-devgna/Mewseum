package app.mewseum

import android.content.Intent
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class GalleryTab(val label: String, val artwork: Int? = null) {
    Home("Home"),
    Photos("Photos", R.drawable.ic_gallery),
    Cats("Cats", R.drawable.ic_cat),
    Albums("Albums", R.drawable.ic_album)
}

private enum class MediaFilter(val label: String, val type: String? = null) {
    All("All"), Favorites("Favorites"), Images("Photos", "image"), Videos("Videos", "video")
}

@Composable
fun MewseumApp(model: MewseumModel) {
    val library by model.library.collectAsStateWithLifecycle()
    val setup by model.setup.collectAsStateWithLifecycle()
    val quiet by model.quietMotion.collectAsStateWithLifecycle()
    val enabled by model.aiEnabled.collectAsStateWithLifecycle()
    val work by model.work.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val issues by model.issues.collectAsStateWithLifecycle()
    val shortcut by model.shortcut.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(GalleryTab.Home) }
    var filter by rememberSaveable { mutableStateOf(MediaFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var currentAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var currentCat by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var editCat by remember { mutableStateOf<Cat?>(null) }
    var editAlbum by remember { mutableStateOf<Album?>(null) }
    var pickAlbum by remember { mutableStateOf<Set<String>?>(null) }
    var problems by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var visualIds by remember { mutableStateOf<List<String>?>(null) }
    var visualLoading by remember { mutableStateOf(false) }
    var visualRequest by remember { mutableStateOf<String?>(null) }
    var exportSelection by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(IMPORT_LIMIT)) {
        if (it.isNotEmpty()) {
            tab = GalleryTab.Photos
            model.import(it)
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(model::restore)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) model.export(it, exportSelection?.toSet())
        exportSelection = null
    }
    var activeCapture by rememberSaveable { mutableStateOf<String?>(null) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = activeCapture?.let { File(context.cacheDir, "capture/$it") }
        activeCapture = null
        if (file != null && success) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.originals", file)
            tab = GalleryTab.Photos
            model.import(listOf(uri)) { file.delete() }
        } else file?.delete()
    }
    val takePhoto = {
        try {
            val folder = File(context.cacheDir, "capture").apply { mkdirs() }
            val image = File.createTempFile("camera-", ".jpg", folder)
            activeCapture = image.name
            capture.launch(FileProvider.getUriForFile(context, "${context.packageName}.originals", image))
        } catch (_: Exception) {
            activeCapture?.let { File(context.cacheDir, "capture/$it").delete() }
            activeCapture = null
            model.notice.value = "Android couldn’t open a camera."
        }
    }
    val add = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    val restoreAction = { restore.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
    val exportAll = {
        exportSelection = null
        export.launch("Mewseum-${java.time.LocalDate.now()}.zip")
    }
    LaunchedEffect(notice) {
        val message = notice ?: return@LaunchedEffect
        if (snackbar.showSnackbar(message, if (issues.isNotEmpty()) "Details" else null) ==
            SnackbarResult.ActionPerformed) problems = true
        model.notice.value = null
    }
    LaunchedEffect(setup, shortcut) {
        if (setup == true && shortcut != null) {
            when (shortcut) {
                Shortcut.Add -> add()
                Shortcut.Favorites -> {
                    tab = GalleryTab.Photos; filter = MediaFilter.Favorites; query = ""; visualRequest = null
                }
                null -> Unit
            }
            model.shortcut.value = null
        }
    }
    LaunchedEffect(visualRequest, enabled) {
        visualIds = null
        val request = visualRequest ?: return@LaunchedEffect
        if (!enabled) return@LaunchedEffect
        visualLoading = true
        try {
            visualIds = model.ai.search(request)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            model.notice.value = error.message ?: "Visual search is unavailable."
        } finally {
            visualLoading = false
        }
    }
    BackHandler(detail != null || settings || selected.isNotEmpty() || currentAlbum != null ||
        currentCat != null || tab != GalleryTab.Home) {
        when {
            settings -> settings = false
            detail != null -> detail = null
            selected.isNotEmpty() -> selected = arrayListOf()
            currentAlbum != null -> currentAlbum = null
            currentCat != null -> currentCat = null
            else -> tab = GalleryTab.Home
        }
    }
    val shareMemory: (Memory) -> Unit = { memory ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.originals", model.store.fileFor(memory))
        val send = Intent(Intent.ACTION_SEND).setType(memory.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newUri(context.contentResolver, memory.fileName, uri)
        context.startActivity(Intent.createChooser(send, "Share memory"))
    }
    val openMemory = library.photos.firstOrNull { it.id == detail }
    val activeAlbum = library.albums.firstOrNull { it.id == currentAlbum }
    val activeCat = library.cats.firstOrNull { it.id == currentCat }
    val viewingSubgallery = activeAlbum != null || activeCat != null
    val gallery by produceState(emptyList<Memory>(), library, filter, query, visualIds, activeAlbum, activeCat) {
        value = withContext(Dispatchers.Default) {
            val byId = library.photos.associateBy(Memory::id)
            when {
                activeAlbum != null -> library.photos.filter { matchesAlbum(activeAlbum, it) }
                activeCat != null -> library.photos.filter { activeCat.id in it.catIds }
                visualIds != null -> visualIds.orEmpty().mapNotNull(byId::get).filter {
                    (filter != MediaFilter.Favorites || it.favorite) && (filter.type == null || it.mediaType == filter.type)
                }
                query.isBlank() -> library.photos.filter {
                    (filter != MediaFilter.Favorites || it.favorite) && (filter.type == null || it.mediaType == filter.type)
                }
                else -> searchMemories(library, query, LibraryFilter(filter == MediaFilter.Favorites, filter.type))
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (setup == true && openMemory == null && selected.isEmpty()) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    GalleryTab.entries.forEach { item ->
                        NavigationBarItem(selected = tab == item, onClick = {
                            tab = item; currentAlbum = null; currentCat = null
                        }, icon = {
                            val artwork = item.artwork
                            if (artwork == null) Icon(Icons.Outlined.Home, null)
                            else Icon(painterResource(artwork), null)
                        }, label = { Text(item.label) })
                    }
                }
            }
        }
    ) { insets ->
        val surface = Modifier.fillMaxSize().padding(insets)
        when {
            setup == null -> Box(surface, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            setup == false -> Welcome(surface, model::completeSetup)
            openMemory != null -> MemoryDetail(
                surface, openMemory, library.cats, model.store, back = { detail = null },
                onShare = { shareMemory(openMemory) },
                onAlbum = { pickAlbum = setOf(openMemory.id) },
                onChange = { action -> model.edit { model.store.edit(openMemory.id, action) } },
                onDelete = { model.edit { model.store.delete(openMemory); detail = null } },
            )
            else -> Column(surface) {
                Header(
                    title = activeAlbum?.name ?: activeCat?.name ?: if (tab == GalleryTab.Home) "Mewseum" else tab.label,
                    back = if (viewingSubgallery) ({ currentAlbum = null; currentCat = null; selected = arrayListOf() }) else null,
                    settings = { settings = true },
                    action = when {
                        activeAlbum != null -> ({ editAlbum = activeAlbum })
                        activeCat != null -> ({ editCat = activeCat })
                        tab == GalleryTab.Cats -> ({ editCat = Cat(name = "") })
                        tab == GalleryTab.Albums -> ({ editAlbum = Album(name = "") })
                        else -> add
                    },
                    actionLabel = when {
                        viewingSubgallery -> "Edit"
                        tab == GalleryTab.Cats -> "New cat"
                        tab == GalleryTab.Albums -> "New album"
                        else -> "Add photos and videos"
                    },
                )
                if (selected.isNotEmpty()) {
                    SelectionBar(selected.size,
                        clear = { selected = arrayListOf() },
                        album = { pickAlbum = selected.toSet() },
                        favorite = {
                            val snapshot = selected.toSet()
                            model.edit { model.store.setFavorites(snapshot, true); selected = arrayListOf() }
                        },
                        remove = activeAlbum?.let { group -> {
                            val snapshot = selected.toSet()
                            model.edit { model.store.setMembership(group.id, snapshot, false); selected = arrayListOf() }
                        } },
                        export = {
                            exportSelection = ArrayList(selected)
                            export.launch("Mewseum-selection.zip")
                        },
                    )
                }
                when {
                    tab == GalleryTab.Photos || viewingSubgallery -> {
                        if (!viewingSubgallery && selected.isEmpty()) {
                            SearchTools(query, { query = it; visualRequest = null },
                                filter, { filter = it }, enabled, visualIds != null, visualLoading) {
                                visualRequest = if (visualRequest != null) null else query.trim().ifBlank { null }
                            }
                        }
                        Gallery(
                            gallery, selected, model.store,
                            onClick = { memory ->
                                if (selected.isEmpty()) detail = memory.id else selected = toggle(selected, memory.id)
                            },
                            onLongClick = { selected = toggle(selected, it.id) },
                            onFavorite = { memory -> model.edit { model.store.edit(memory.id) { it.copy(favorite = !it.favorite) } } },
                            empty = {
                                EmptyLibrary(
                                    if (query.isNotBlank() && !viewingSubgallery) "No matching memories" else "Nothing here yet",
                                    if (query.isNotBlank() && !viewingSubgallery) "Try another search or clear a filter."
                                    else if (viewingSubgallery) "Add memories from Photos or a memory’s details."
                                    else "Add a photo or video from your phone to begin.",
                                    action = if (query.isBlank() && !viewingSubgallery) ({ Button(onClick = add) { Text("Add memories") } }) else null,
                                )
                            },
                        )
                    }
                    tab == GalleryTab.Home -> Home(
                        library, model.store, quiet, add, restoreAction, takePhoto,
                        favorites = { tab = GalleryTab.Photos; filter = MediaFilter.Favorites; query = ""; visualRequest = null },
                        photos = { tab = GalleryTab.Photos; filter = MediaFilter.All; query = ""; visualRequest = null },
                        open = { detail = it.id },
                    )
                    tab == GalleryTab.Cats -> CatList(library, model.store, { currentCat = it.id }) {
                        editCat = Cat(name = "")
                    }
                    tab == GalleryTab.Albums -> AlbumList(library, model.store, { currentAlbum = it.id }) {
                        editAlbum = Album(name = "")
                    }
                }
            }
        }
    }
    if (settings) Settings(model, quiet, enabled, exportAll, restoreAction) { settings = false }
    editCat?.let { cat ->
        CatEditor(cat, library.photos.filter { cat.id in it.catIds }, { editCat = null }, { updated ->
            model.edit { model.store.saveCat(updated); editCat = null }
        }, if (cat.name.isBlank()) null else ({
            model.edit { model.store.deleteCat(cat.id); editCat = null; currentCat = null }
        }))
    }
    editAlbum?.let { group ->
        AlbumEditor(group, library.cats, { editAlbum = null }, { updated ->
            model.edit { model.store.saveAlbum(updated); editAlbum = null }
        }, if (group.name.isBlank()) null else ({
            model.edit { model.store.deleteAlbum(group.id); editAlbum = null; currentAlbum = null }
        }))
    }
    pickAlbum?.let { ids ->
        PickAlbum(library.albums, { pickAlbum = null }, { group ->
            model.edit { model.store.setMembership(group.id, ids, true); pickAlbum = null; selected = arrayListOf() }
        }, { name ->
            model.edit { model.store.saveAlbum(Album(name = name, photoIds = ids.toList())); pickAlbum = null; selected = arrayListOf() }
        })
    }
    work?.let { status ->
        AlertDialog(
            onDismissRequest = {}, title = { Text(status.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (status.total > 0) {
                        LinearProgressIndicator(progress = { status.complete.toFloat() / status.total }, Modifier.fillMaxWidth())
                        Text("${status.complete} of ${status.total}")
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = model::cancelWork) { Text("Stop") } },
        )
    }
    if (problems) AlertDialog(
        onDismissRequest = { problems = false }, title = { Text("Import details") },
        text = { LazyColumn { items(issues) { Text(it, Modifier.padding(bottom = 8.dp)) } } },
        confirmButton = { TextButton(onClick = { problems = false; model.issues.value = emptyList() }) { Text("Done") } },
    )
}

private fun toggle(current: List<String>, id: String) =
    ArrayList(if (id in current) current - id else current + id)

@Composable
private fun Header(title: String, back: (() -> Unit)?, settings: () -> Unit, action: () -> Unit, actionLabel: String) {
    Row(Modifier.fillMaxWidth().padding(start = if (back == null) 20.dp else 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        back?.let { IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
        IconButton(onClick = settings) { Icon(Icons.Outlined.Settings, "Settings") }
        FilledTonalIconButton(onClick = action, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
            Icon(if (actionLabel == "Edit") Icons.Default.Edit else Icons.Default.Add, actionLabel)
        }
    }
}

@Composable
private fun Welcome(modifier: Modifier, continueSetup: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Mewseum", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { continueSetup("") }) { Text("Skip") }
            }
        }
        item { Image(painterResource(R.drawable.museum_welcome), null, Modifier.fillMaxWidth().heightIn(max = 275.dp)) }
        item {
            Text("A little museum\nfor your cat.", style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.fillMaxWidth())
        }
        item {
            Text("Keep their tiny adventures in one place. Your library lives on this device.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Cat name (optional)") })
        }
        item {
            Button(onClick = { continueSetup(name) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text("Open my museum")
            }
        }
    }
}

@Composable
private fun Home(library: LibrarySnapshot, store: LibraryStore, quiet: Boolean, add: () -> Unit,
    restore: () -> Unit, takePhoto: () -> Unit, favorites: () -> Unit, photos: () -> Unit, open: (Memory) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Image(painterResource(R.drawable.museum_welcome), null,
                        Modifier.fillMaxWidth().heightIn(max = 228.dp))
                    Text(if (library.photos.isEmpty()) "The gallery is yours." else "The little things they do.",
                        style = MaterialTheme.typography.headlineMedium)
                    Text(
                        if (library.photos.isEmpty()) "Open with a favorite photo, a tiny video, or a backup from Mewseum."
                        else "${library.photos.size} ${if (library.photos.size == 1) "memory" else "memories"} in your museum.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(add, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(7.dp))
                        Text("Add photos & videos")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(takePhoto) { Text("Take a photo") }
                        if (library.photos.isEmpty()) TextButton(restore) { Text("Restore a backup") }
                    }
                }
            }
        }
        item {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text("Mimi", style = MaterialTheme.typography.titleMedium)
                        Text("Pet your museum companion.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Mimi(quiet)
                }
            }
        }
        if (library.photos.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent memories", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(photos) { Text("See all") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    library.photos.take(3).forEach { memory ->
                        Surface(onClick = { open(memory) }, modifier = Modifier.weight(1f).aspectRatio(1f),
                            shape = MaterialTheme.shapes.medium) {
                            MemoryImage(store, memory, Modifier.fillMaxSize())
                        }
                    }
                }
            }
            item { OutlinedButton(favorites, Modifier.fillMaxWidth()) { Text("Open favorites") } }
        }
    }
}

@Composable
private fun SearchTools(query: String, change: (String) -> Unit, filter: MediaFilter,
    setFilter: (MediaFilter) -> Unit, enabled: Boolean, visual: Boolean, loading: Boolean, searchVisual: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(query, change, Modifier.fillMaxWidth(), singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, label = { Text("Search your museum") },
            trailingIcon = if (query.isBlank()) null else ({
                IconButton(onClick = { change("") }) { Icon(Icons.Default.Close, "Clear search") }
            }))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            MediaFilter.entries.forEach { value ->
                FilterChip(filter == value, { setFilter(value) }, label = { Text(value.label) })
            }
        }
        if (enabled) {
            TextButton(searchVisual, enabled = (query.isNotBlank() || visual) && !loading) {
                Text(if (loading) "Searching on this device…" else if (visual) "Back to metadata results" else "Search by what’s in the photo")
            }
        }
    }
}

@Composable
private fun Gallery(photos: List<Memory>, selected: List<String>, store: LibraryStore, onClick: (Memory) -> Unit,
    onLongClick: (Memory) -> Unit, onFavorite: (Memory) -> Unit, empty: @Composable () -> Unit) {
    if (photos.isEmpty()) {
        LazyColumn { item { empty() } }
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(155.dp), contentPadding = PaddingValues(13.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        items(photos, key = Memory::id) { memory ->
            val marked = memory.id in selected
            val haptics = LocalHapticFeedback.current
            Box(
                Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .combinedClickable(onClickLabel = if (selected.isEmpty()) "Open ${memory.fileName}" else "Toggle selection",
                        onClick = { onClick(memory) }, onLongClickLabel = "Select memory", onLongClick = { onLongClick(memory) }),
            ) {
                MemoryImage(store, memory, Modifier.matchParentSize())
                if (memory.isVideo) {
                    Surface(Modifier.align(Alignment.BottomStart).padding(7.dp), shape = CircleShape) {
                        Icon(Icons.Default.PlayArrow, "Video", Modifier.padding(6.dp))
                    }
                }
                when {
                    marked -> Icon(Icons.Default.Check, "Selected", Modifier.align(Alignment.TopEnd).padding(8.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(7.dp))
                    selected.isEmpty() -> FilledTonalIconButton(
                        onClick = { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onFavorite(memory) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(if (memory.favorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                            if (memory.favorite) "Remove favorite" else "Favorite")
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemoryImage(store: LibraryStore, memory: Memory, modifier: Modifier, detail: Boolean = false) {
    val preview by produceState<ImageBitmap?>(null, memory.hash, detail) {
        value = store.thumbnail(memory, detail)?.asImageBitmap()
    }
    val bitmap = preview
    if (bitmap != null) {
        Image(bitmap, memory.caption.ifBlank { memory.fileName }, modifier,
            contentScale = if (detail) ContentScale.Fit else ContentScale.Crop)
    } else Box(modifier, contentAlignment = Alignment.Center) {
        Icon(if (memory.isVideo) Icons.Outlined.PlayArrow else Icons.Outlined.Face, null)
    }
}

@Composable
private fun SelectionBar(count: Int, clear: () -> Unit, album: () -> Unit, favorite: () -> Unit,
    remove: (() -> Unit)?, export: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(clear) { Text("$count selected · Clear") }
            TextButton(album) { Text("Add to album") }
            TextButton(favorite) { Text("Favorite") }
            remove?.let { TextButton(it) { Text("Remove from album") } }
            TextButton(export) { Text("Export ZIP") }
        }
    }
}

@Composable
private fun CatList(library: LibrarySnapshot, store: LibraryStore, open: (Cat) -> Unit, add: () -> Unit) {
    if (library.cats.isEmpty()) {
        EmptyLibrary("Meet your cats", "Add a profile to bring all of one cat’s memories together.") {
            Button(add) { Text("Create a cat profile") }
        }
    } else LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        items(library.cats, key = Cat::id) { cat ->
            val memories = library.photos.filter { cat.id in it.catIds }
            GroupRow(cat.name, cat.nickname ?: "${memories.size} memories",
                library.photos.firstOrNull { it.id == cat.coverPhotoId } ?: memories.firstOrNull(), store) { open(cat) }
        }
    }
}

@Composable
private fun AlbumList(library: LibrarySnapshot, store: LibraryStore, open: (Album) -> Unit, add: () -> Unit) {
    if (library.albums.isEmpty()) {
        EmptyLibrary("Room for a collection", "Gather a favorite chapter, or set rules for an album that grows on its own.",
            art = R.drawable.mimi_celebrate) { Button(add) { Text("Create an album") } }
    } else LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        items(library.albums, key = Album::id) { album ->
            val memories = library.photos.filter { matchesAlbum(album, it) }
            GroupRow(album.name, "${memories.size} memories${if (album.rule != null) " · Smart album" else ""}",
                memories.firstOrNull(), store) { open(album) }
        }
    }
}

@Composable
private fun GroupRow(title: String, subtitle: String, cover: Memory?, store: LibraryStore, open: () -> Unit) {
    Surface(onClick = open, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val square = Modifier.size(66.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.tertiaryContainer)
            if (cover != null) MemoryImage(store, cover, square)
            else Image(painterResource(R.drawable.mimi_still), null, square.padding(5.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(6.dp))
        }
    }
}
