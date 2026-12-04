package app.mewseum

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.isSpecified
import androidx.core.view.WindowCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.work.WorkInfo

@Composable
internal fun MemoryDetail(modifier: Modifier, memory: Memory, cats: List<Cat>, store: LibraryStore,
    nearby: List<Memory>, back: () -> Unit, navigate: (Memory) -> Unit,
    onShare: () -> Unit, onAlbum: () -> Unit, onChange: ((Memory) -> Memory) -> Unit,
    onSimilar: (() -> Unit)?, onEditPhoto: (Int, Boolean, Float) -> Unit,
    onStudio: (StudioTool, PhotoPoint?) -> Unit, onDelete: () -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val lightStatus = bars?.isAppearanceLightStatusBars
        val lightNav = bars?.isAppearanceLightNavigationBars
        if (bars != null) {
            bars.isAppearanceLightStatusBars = false
            bars.isAppearanceLightNavigationBars = false
        }
        onDispose {
            if (bars != null) {
                bars.isAppearanceLightStatusBars = lightStatus == true
                bars.isAppearanceLightNavigationBars = lightNav == true
            }
        }
    }
    var edit by rememberSaveable(memory.id) { mutableStateOf(false) }
    var info by rememberSaveable(memory.id) { mutableStateOf(false) }
    var delete by rememberSaveable(memory.id) { mutableStateOf(false) }
    var quickEdit by rememberSaveable(memory.id) { mutableStateOf(false) }
    var studio by rememberSaveable(memory.id) { mutableStateOf(false) }
    var subjectTool by rememberSaveable(memory.id) { mutableStateOf<StudioTool?>(null) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    val photos = if (nearby.any { it.id == memory.id }) nearby else listOf(memory)
    val pager = rememberPagerState(photos.indexOfFirst { it.id == memory.id }.coerceAtLeast(0)) { photos.size }
    val strip = rememberLazyListState()
    val currentPhotos by rememberUpdatedState(photos)
    val onNavigate by rememberUpdatedState(navigate)
    LaunchedEffect(memory.id, photos) {
        val requested = photos.indexOfFirst { it.id == memory.id }
        if (requested >= 0 && pager.settledPage != requested && !pager.isScrollInProgress) {
            pager.scrollToPage(requested)
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { page -> currentPhotos.getOrNull(page)?.let(onNavigate) }
    }
    LaunchedEffect(pager.settledPage, chrome) {
        if (chrome && photos.size > 1) strip.animateScrollToItem((pager.settledPage - 2).coerceAtLeast(0))
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize().background(Color(0xff0d0e0d))) {
        HorizontalPager(pager, modifier = Modifier.fillMaxSize(), key = { photos[it].id }) { page ->
            val photo = photos[page]
            val frame = Modifier.fillMaxSize().clip(androidx.compose.ui.graphics.RectangleShape)
            if (photo.isVideo && page == pager.settledPage) {
                val playableFrame = if (chrome) frame.statusBarsPadding().navigationBarsPadding()
                    .padding(top = 50.dp, bottom = if (photos.size > 1) 117.dp else 67.dp) else frame
                VideoViewer(photo, store, playableFrame)
            } else if (photo.isVideo) MemoryImage(store, photo, frame, detail = true)
            else ZoomablePhoto(store, photo, frame) { chrome = !chrome }
        }
        AnimatedVisibility(chrome, modifier = Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color(0xca080908), Color.Transparent))).statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ViewerButton(Icons.AutoMirrored.Filled.ArrowBack, "Back to library", back)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val timestamp = (memory.capturedAt ?: memory.importedAt).take(10)
                    val day = runCatching { java.time.LocalDate.parse(timestamp).format(
                        java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)) }.getOrDefault(timestamp)
                    Text(day, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (photos.size > 1) Text("${pager.settledPage + 1} of ${photos.size}", color = Color(0xffe5e5e2),
                        style = MaterialTheme.typography.labelMedium)
                }
                ViewerButton(Icons.Default.Info, "Photo information") { info = true }
            }
        }
        AnimatedVisibility(chrome, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.Transparent, Color(0xca080908), Color(0xff0d0e0d))))
                    .navigationBarsPadding().padding(top = 19.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (photos.size > 1) {
                    LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp)) {
                        items(photos.size, key = { photos[it].id }) { index ->
                            val photo = photos[index]
                            val selected = pager.settledPage == index
                            Surface(onClick = { scope.launch { pager.animateScrollToPage(index) } },
                                modifier = Modifier.size(47.dp, 45.dp).then(
                                    if (selected) Modifier.border(1.dp, Color.White, MaterialTheme.shapes.small) else Modifier),
                                shape = MaterialTheme.shapes.small) {
                                MemoryImage(store, photo, Modifier.fillMaxSize())
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally)) {
                    ViewerButton(Icons.Default.Share, "Share", onShare)
                    ViewerButton(if (memory.favorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        if (memory.favorite) "Remove favorite" else "Favorite") {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                        onChange { it.copy(favorite = !it.favorite) }
                    }
                    if (!memory.isVideo) ViewerButton(Icons.Default.Star, "Photo studio") { studio = true }
                    ViewerButton(Icons.Default.MoreVert, "More photo actions") { info = true }
                }
            }
        }
    }
    if (info) PhotoInformation(memory, cats, { info = false }, onChange, edit = { info = false; edit = true },
        album = { info = false; onAlbum() }, similar = onSimilar?.let { { info = false; it() } },
        remove = { info = false; delete = true })
    if (studio) StudioActions(memory, close = { studio = false },
        edit = { studio = false; quickEdit = true },
        selected = { tool ->
            studio = false
            if (tool == StudioTool.Enhance) onStudio(tool, null) else subjectTool = tool
        })
    subjectTool?.let { tool ->
        ChooseSubject(memory, store, tool, close = { subjectTool = null }) { point ->
            subjectTool = null
            onStudio(tool, point)
        }
    }
    if (edit) MemoryEditor(memory, cats, { edit = false }) { caption, tags, catIds, url ->
        onChange { latest ->
            latest.copy(caption = caption, tags = tags, catIds = catIds, sourceUrl = url,
                suggestedTags = latest.suggestedTags - tags.toSet(), rejectedTags = latest.rejectedTags - tags.toSet())
        }
        edit = false
    }
    if (quickEdit) QuickEdit(memory, store, { quickEdit = false }) { turns, square, light ->
        quickEdit = false
        onEditPhoto(turns, square, light)
    }
    if (delete) ConfirmDelete("Move this memory?", "You can get it back from Recently deleted.",
        { delete = false }, { delete = false; onDelete() })
}

@Composable
private fun ViewerButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, action: () -> Unit) {
    IconButton(action, modifier = Modifier.size(48.dp).background(Color(0x80333132), CircleShape)) {
        Icon(icon, label, tint = Color.White)
    }
}

@Composable
private fun ZoomablePhoto(store: LibraryStore, photo: Memory, modifier: Modifier, toggleChrome: () -> Unit) {
    var zoom by remember(photo.id) { mutableFloatStateOf(1f) }
    var position by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var viewport by remember(photo.id) { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val toggle by rememberUpdatedState(toggleChrome)
    val transform = rememberTransformableState { centroid, change, pan, _ ->
        val next = (zoom * change).coerceIn(1f, 6f)
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val pin = if (centroid.isSpecified) centroid - center else Offset.Zero
        val ratio = next / zoom
        position = if (next <= 1f) Offset.Zero else position * ratio + pin * (1f - ratio) + pan
        zoom = next
    }
    Box(modifier.onSizeChanged { viewport = it }.transformable(transform, canPan = { zoom > 1f })
        .pointerInput(photo.id) {
            detectTapGestures(onTap = { toggle() }, onDoubleTap = { point ->
                val next = if (zoom == 1f) 2.5f else 1f
                val center = Offset(size.width / 2f, size.height / 2f)
                position = if (next == 1f) Offset.Zero else (point - center) * (1f - next)
                zoom = next
            })
        }, contentAlignment = Alignment.Center) {
        MemoryImage(store, photo, Modifier.matchParentSize().graphicsLayer {
            val fit = minOf(size.width / photo.width.coerceAtLeast(1), size.height / photo.height.coerceAtLeast(1))
            val limitX = ((photo.width * fit * zoom - size.width) / 2f).coerceAtLeast(0f)
            val limitY = ((photo.height * fit * zoom - size.height) / 2f).coerceAtLeast(0f)
            translationX = position.x.coerceIn(-limitX, limitX)
            translationY = position.y.coerceIn(-limitY, limitY)
            scaleX = zoom
            scaleY = zoom
        }, detail = true)
    }
}

@Composable
private fun sheetBottomPadding() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(16.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoInformation(memory: Memory, cats: List<Cat>, close: () -> Unit,
    change: ((Memory) -> Memory) -> Unit, edit: () -> Unit, album: () -> Unit,
    similar: (() -> Unit)?, remove: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp,
            bottom = 20.dp + sheetBottomPadding()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                Text(memory.caption.ifBlank { "About this memory" }, style = MaterialTheme.typography.headlineMedium)
                Text(memory.fileName, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val names = cats.filter { it.id in memory.catIds }.map(Cat::name)
                if (names.isNotEmpty() || memory.tags.isNotEmpty()) Text((names + memory.tags).joinToString(" · "))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(edit) { Text("Edit details") }
                    OutlinedButton(album) { Text("Add to album") }
                    similar?.let { TextButton(it) { Text("Find similar") } }
                }
            }
            memory.sourceUrl?.takeIf(::validSource)?.let { link ->
                item { TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                }) { Text("Open source link") } }
            }
            val pending = memory.suggestedTags.filter { it !in memory.tags && it !in memory.rejectedTags }
            if (pending.isNotEmpty()) item { Text("Suggested tags", style = MaterialTheme.typography.titleLarge) }
            items(pending, key = { it }) { tag ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tag, Modifier.weight(1f))
                    IconButton(onClick = {
                        change { latest -> latest.copy(tags = cleanTags(latest.tags + tag),
                            suggestedTags = latest.suggestedTags - tag, rejectedTags = latest.rejectedTags - tag) }
                    }) { Icon(Icons.Default.Check, "Accept $tag") }
                    IconButton(onClick = {
                        change { latest -> latest.copy(suggestedTags = latest.suggestedTags - tag,
                            rejectedTags = cleanTags(latest.rejectedTags + tag)) }
                    }) { Icon(Icons.Default.Close, "Dismiss $tag") }
                }
            }
            item { TextButton(remove) { Text("Move to Recently deleted", color = MaterialTheme.colorScheme.error) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioActions(memory: Memory, close: () -> Unit, edit: () -> Unit, selected: (StudioTool) -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 20.dp + sheetBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Photo studio", style = MaterialTheme.typography.headlineMedium)
            OutlinedButton(edit, Modifier.fillMaxWidth()) { Text("Crop, rotate, or brighten") }
            StudioTool.entries.filter { it != StudioTool.Enhance || maxOf(memory.width, memory.height) <= 1024 }
                .forEach { tool -> FilledTonalButton({ selected(tool) }, Modifier.fillMaxWidth()) { Text(tool.label) } }
            Text("Edits are saved as new photos.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseSubject(photo: Memory, store: LibraryStore, tool: StudioTool, close: () -> Unit,
    save: (PhotoPoint) -> Unit) {
    var point by remember { mutableStateOf<PhotoPoint?>(null) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 20.dp + sheetBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tool.label, style = MaterialTheme.typography.headlineMedium)
            Text("Tap the part you want to keep.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            BoxWithConstraints(Modifier.fillMaxWidth().height(218.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                val ratio = photo.width.toFloat() / photo.height.coerceAtLeast(1)
                val width = minOf(maxWidth, maxHeight * ratio)
                val height = width / ratio
                val p = point
                Box(Modifier.size(width, height).pointerInput(photo.id) {
                    detectTapGestures { pixel ->
                        point = PhotoPoint((pixel.x / size.width).coerceIn(0f, 1f), (pixel.y / size.height).coerceIn(0f, 1f))
                    }
                }) {
                    MemoryImage(store, photo, Modifier.matchParentSize(), detail = true)
                    if (p != null) Box(Modifier.offset(x = width * p.x - 11.dp, y = height * p.y - 11.dp)
                        .size(22.dp).border(2.dp, Color.White, CircleShape).background(Color(0x708ebc47), CircleShape))
                }
            }
            Button(onClick = { point?.let(save) }, enabled = point != null, modifier = Modifier.fillMaxWidth()) {
                Text(if (tool == StudioTool.Sticker) "Save sticker" else "Save portrait")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickEdit(memory: Memory, store: LibraryStore, close: () -> Unit,
    save: (Int, Boolean, Float) -> Unit) {
    var turns by rememberSaveable { mutableIntStateOf(0) }
    var square by rememberSaveable { mutableStateOf(false) }
    var light by rememberSaveable { mutableFloatStateOf(0f) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 20.dp + sheetBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit photo", style = MaterialTheme.typography.headlineMedium)
            Box((if (square) Modifier.size(208.dp).align(Alignment.CenterHorizontally)
                else Modifier.fillMaxWidth().height(208.dp)).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant)) {
                MemoryImage(store, memory, Modifier.matchParentSize().graphicsLayer {
                    rotationZ = turns * 90f
                    val factor = if (turns % 2 == 1) size.height / size.width else 1f
                    scaleX = factor
                    scaleY = factor
                }, detail = !square, brightness = light)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedButton({ turns = (turns + 1) % 4 }) { Text("Rotate") }
                FilterChip(square, { square = !square }, label = { Text("Square crop") })
            }
            Text("Brightness", style = MaterialTheme.typography.labelLarge)
            Slider(light, { light = it }, valueRange = (-.3f)..(.3f))
            Button(onClick = { save(turns, square, light) }, Modifier.fillMaxWidth(),
                enabled = turns != 0 || square || light != 0f) { Text("Save a copy") }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoViewer(memory: Memory, store: LibraryStore, frame: Modifier) {
    val context = LocalContext.current
    var failed by remember(memory.id) { mutableStateOf(false) }
    var player by remember(memory.id) { mutableStateOf<ExoPlayer?>(null) }
    LifecycleResumeEffect(memory.id) {
        val active = ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed = true }
            })
            setMediaItem(MediaItem.fromUri(Uri.fromFile(store.fileFor(memory))))
            playWhenReady = false
            prepare()
        }
        player = active
        onPauseOrDispose {
            player = null
            active.release()
        }
    }
    if (failed) Box(frame.padding(16.dp), contentAlignment = Alignment.Center) {
        Text("Android couldn’t play this video. You can still share the original.")
    } else AndroidView(
        modifier = frame,
        factory = { PlayerView(it).apply { useController = true; controllerAutoShow = true } },
        update = { it.player = player; if (player != null) it.showController() },
    )
}

@Composable
private fun MemoryEditor(memory: Memory, cats: List<Cat>, dismiss: () -> Unit,
    save: (String, List<String>, List<String>, String?) -> Unit) {
    var caption by rememberSaveable { mutableStateOf(memory.caption) }
    var tags by rememberSaveable { mutableStateOf(memory.tags.joinToString(", ")) }
    var url by rememberSaveable { mutableStateOf(memory.sourceUrl.orEmpty()) }
    var selection by rememberSaveable { mutableStateOf(ArrayList(memory.catIds)) }
    val source = url.trim()
    val linkValid = source.isBlank() || validSource(source)
    Form("Edit memory", dismiss, canSave = linkValid, save = {
        save(caption.trim(), cleanTags(tags.split(',')), selection, source.ifBlank { null })
    }) {
        EditorField("Caption", caption, { caption = it.take(4000) }, singleLine = false)
        EditorField("Tags, separated by commas", tags, { tags = it.take(3000) })
        EditorField("Source link", url, { url = it.take(2000) }, isError = !linkValid)
        ChooseCats(cats, selection) { selection = it }
    }
}

@Composable
internal fun CatEditor(cat: Cat, memories: List<Memory>, dismiss: () -> Unit, save: (Cat) -> Unit, delete: (() -> Unit)?) {
    var name by rememberSaveable { mutableStateOf(cat.name) }
    var nickname by rememberSaveable { mutableStateOf(cat.nickname.orEmpty()) }
    var aliases by rememberSaveable { mutableStateOf(cat.aliases.joinToString(", ")) }
    var note by rememberSaveable { mutableStateOf(cat.note) }
    var cover by rememberSaveable { mutableStateOf(cat.coverPhotoId) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    Form(if (delete == null) "New cat" else "Edit cat", dismiss, name.isNotBlank(), save = {
        save(cat.copy(name = name.trim(), nickname = nickname.trim().ifBlank { null },
            aliases = aliases.split(',').map { it.trim().take(100) }.filter(String::isNotBlank).distinct().take(15),
            note = note.trim(), coverPhotoId = cover))
    }) {
        EditorField("Name", name, { name = it.take(100) })
        EditorField("Nickname", nickname, { nickname = it.take(100) })
        EditorField("Search aliases, separated by commas", aliases, { aliases = it.take(1600) })
        EditorField("Notes", note, { note = it.take(2000) }, singleLine = false)
        if (memories.isNotEmpty()) {
            var menu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menu = true }) {
                    Text(if (cover == null) "Choose cover" else "Change cover")
                }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Automatic") }, onClick = { cover = null; menu = false })
                    for (memory in memories.take(40)) {
                        DropdownMenuItem(text = { Text(memory.fileName.take(40)) }, onClick = { cover = memory.id; menu = false })
                    }
                }
            }
        }
        delete?.let { TextButton(onClick = { confirm = true }) { Text("Delete cat profile") } }
    }
    if (confirm && delete != null) ConfirmDelete("Delete this cat profile?",
        "Their photos and videos stay in your library.", { confirm = false }, delete)
}

@Composable
internal fun AlbumEditor(album: Album, cats: List<Cat>, dismiss: () -> Unit, save: (Album) -> Unit, delete: (() -> Unit)?) {
    var name by rememberSaveable { mutableStateOf(album.name) }
    var description by rememberSaveable { mutableStateOf(album.description) }
    var smart by rememberSaveable { mutableStateOf(album.rule != null) }
    var favorite by rememberSaveable { mutableStateOf(album.rule?.favoritesOnly == true) }
    var tags by rememberSaveable { mutableStateOf(album.rule?.tags.orEmpty().joinToString(", ")) }
    var selection by rememberSaveable { mutableStateOf(ArrayList(album.rule?.catIds.orEmpty())) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    Form(if (delete == null) "New album" else "Edit album", dismiss, name.isNotBlank(), save = {
        save(album.copy(name = name.trim(), description = description.trim(),
            rule = if (smart) AlbumRule(selection, cleanTags(tags.split(',')), favorite) else null))
    }) {
        EditorField("Name", name, { name = it.take(100) })
        EditorField("Description", description, { description = it.take(2000) }, singleLine = false)
        ToggleRow("Smart album", smart, { smart = it })
        if (smart) {
            ToggleRow("Favorites only", favorite, { favorite = it })
            EditorField("Required tags, separated by commas", tags, { tags = it.take(3000) })
            ChooseCats(cats, selection) { selection = it }
        }
        delete?.let { TextButton(onClick = { confirm = true }) { Text("Delete album") } }
    }
    if (confirm && delete != null) ConfirmDelete("Delete this album?", "Its memories stay in your library.",
        { confirm = false }, delete)
}

@Composable
internal fun PickAlbum(albums: List<Album>, dismiss: () -> Unit, select: (Album) -> Unit, create: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Add to album") }, text = {
        LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(albums, key = Album::id) { album ->
                OutlinedButton({ select(album) }, Modifier.fillMaxWidth()) { Text(album.name) }
            }
            item { EditorField("Or name a new album", name, { name = it.take(100) }) }
        }
    }, confirmButton = {
        Button(enabled = name.isNotBlank(), onClick = { create(name.trim()) }) { Text("Create and add") }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Settings(model: MewseumModel, quiet: Boolean, enabled: Boolean, export: () -> Unit,
    restore: () -> Unit, dismiss: () -> Unit) {
    val indexing by model.ai.indexing.collectAsStateWithLifecycle(initialValue = emptyList())
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 20.dp + sheetBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
            ToggleRow("Help organize my photos", enabled, model::setAi)
            Text("Find cats, scenes, and text in photos. Everything stays on this phone.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (enabled && indexing.isNotEmpty() && indexing.all { it.state.isFinished } &&
                indexing.any { it.state == WorkInfo.State.FAILED }) {
                TextButton(model.ai::enqueue) { Text("Try organizing again") }
            }
            ToggleRow("Use a still Mimi", quiet, model::preferStill)
            HorizontalDivider()
            Text("Backups", style = MaterialTheme.typography.titleLarge)
            OutlinedButton(export, Modifier.fillMaxWidth()) { Text("Export my library") }
            OutlinedButton(restore, Modifier.fillMaxWidth()) { Text("Restore ZIP backup") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewPets(group: PetGroup, library: LibrarySnapshot, store: LibraryStore, close: () -> Unit,
    onSave: (Set<String>, String?) -> Unit) {
    val existing = library.cats.firstOrNull { it.id == group.suggestedCatId }
    var name by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(ArrayList(group.memoryIds)) }
    val photos = library.photos.filter { it.id in group.memoryIds }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 19.dp, top = 19.dp, end = 19.dp,
            bottom = 19.dp + sheetBottomPadding()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(existing?.let { "Could this be ${it.name}?" } ?: "A familiar face",
                    style = MaterialTheme.typography.headlineMedium)
                Text("Keep the photos that belong together.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(photos, key = Memory::id) { photo ->
                ToggleRow(photo.caption.ifBlank { "Photo from ${(photo.capturedAt ?: photo.importedAt).take(10)}" },
                    photo.id in selected, { checked ->
                        selected = ArrayList(if (checked) selected + photo.id else selected - photo.id)
                    }, thumbnail = {
                        MemoryImage(store, photo, Modifier.size(55.dp).clip(MaterialTheme.shapes.small))
                    })
            }
            if (existing == null) item { EditorField("What’s their name?", name, { name = it.take(100) }) }
            item {
                Button(onClick = { onSave(selected.toSet(), if (existing == null) name else null) },
                    Modifier.fillMaxWidth(), enabled = selected.isNotEmpty() && (existing != null || name.isNotBlank())) {
                    Text(if (existing == null) "Make their profile" else "Add to ${existing.name}")
                }
                TextButton(onClick = { onSave(emptySet(), null) }) { Text("Dismiss suggestion") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrashSheet(photos: List<Memory>, store: LibraryStore, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<Memory?>(null) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 19.dp, top = 19.dp, end = 19.dp,
            bottom = 19.dp + sheetBottomPadding()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("Recently deleted", style = MaterialTheme.typography.headlineMedium) }
            if (photos.isEmpty()) item { Text("Nothing to recover.") }
            items(photos, key = Memory::id) { memory ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MemoryImage(store, memory, Modifier.size(51.dp).clip(MaterialTheme.shapes.small))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(memory.caption.ifBlank { memory.fileName }, maxLines = 1)
                        FlowRow {
                            TextButton(onClick = { scope.launch { store.restoreTrash(memory) } }) { Text("Restore") }
                            TextButton(onClick = { confirm = memory }) { Text("Delete permanently") }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { memory ->
        ConfirmDelete("Delete permanently?", "The original stored in Mewseum will be removed.", { confirm = null }) {
            confirm = null
            scope.launch { store.delete(memory) }
        }
    }
}

@Composable
private fun Form(title: String, dismiss: () -> Unit, canSave: Boolean, save: () -> Unit,
    fields: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp), content = fields)
    }, confirmButton = { Button(save, enabled = canSave) { Text("Save") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
private fun EditorField(label: String, value: String, change: (String) -> Unit, singleLine: Boolean = true, isError: Boolean = false) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4, isError = isError)
}

@Composable
private fun ChooseCats(cats: List<Cat>, selection: List<String>, change: (ArrayList<String>) -> Unit) {
    if (cats.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        cats.forEach { cat ->
            val picked = cat.id in selection
            FilterChip(picked, { change(ArrayList(if (picked) selection - cat.id else selection + cat.id)) },
                label = { Text(cat.name) })
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, change: (Boolean) -> Unit,
    thumbnail: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
        value = checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        if (thumbnail != null) { thumbnail(); Spacer(Modifier.width(10.dp)) }
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun ConfirmDelete(title: String, description: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton(confirm) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
