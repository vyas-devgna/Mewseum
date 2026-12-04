package app.mewseum

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
    back: () -> Unit, onShare: () -> Unit, onAlbum: () -> Unit, onChange: ((Memory) -> Memory) -> Unit,
    onDelete: () -> Unit) {
    val context = LocalContext.current
    var edit by rememberSaveable(memory.id) { mutableStateOf(false) }
    var delete by rememberSaveable(memory.id) { mutableStateOf(false) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Memory", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = { onChange { it.copy(favorite = !it.favorite) } }) {
                Icon(if (memory.favorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                    if (memory.favorite) "Remove favorite" else "Favorite")
            }
            IconButton(onShare) { Icon(Icons.Default.Share, "Share original") }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            item {
                val frame = Modifier.fillMaxWidth().aspectRatio(
                    (memory.width.toFloat() / memory.height).coerceIn(0.82f, 2.1f))
                    .clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceVariant)
                if (memory.isVideo) VideoViewer(memory, store, frame)
                else MemoryImage(store, memory, frame, detail = true)
            }
            item {
                Text(memory.caption.ifBlank { memory.fileName }, style = MaterialTheme.typography.headlineMedium)
                Text(if (memory.capturedAt == null) "Added ${memory.importedAt.take(10)}"
                    else "Captured ${memory.capturedAt.take(10)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = { edit = true }) { Text("Edit details") }
                    OutlinedButton(onAlbum) { Text("Add to album") }
                }
            }
            val names = cats.filter { it.id in memory.catIds }.map(Cat::name)
            if (names.isNotEmpty() || memory.tags.isNotEmpty()) item {
                Text((names + memory.tags).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
            }
            memory.sourceUrl?.takeIf(::validSource)?.let { link ->
                item {
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    }) { Text("Open source link") }
                }
            }
            val pending = memory.suggestedTags.filter { it !in memory.tags && it !in memory.rejectedTags }
            if (pending.isNotEmpty()) item {
                Text("Suggested tags", style = MaterialTheme.typography.titleLarge)
                for (tag in pending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, Modifier.weight(1f))
                        IconButton(onClick = {
                            onChange { latest -> latest.copy(tags = cleanTags(latest.tags + tag),
                                suggestedTags = latest.suggestedTags - tag, rejectedTags = latest.rejectedTags - tag) }
                        }) { Icon(Icons.Default.Check, "Accept $tag") }
                        IconButton(onClick = {
                            onChange { latest -> latest.copy(suggestedTags = latest.suggestedTags - tag,
                                rejectedTags = cleanTags(latest.rejectedTags + tag)) }
                        }) { Icon(Icons.Default.Close, "Dismiss $tag") }
                    }
                }
            }
            item {
                TextButton(onClick = { delete = true }) {
                    Text("Delete from library", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (edit) MemoryEditor(memory, cats, { edit = false }) { caption, tags, catIds, url ->
        onChange { latest ->
            latest.copy(caption = caption, tags = tags, catIds = catIds, sourceUrl = url,
                suggestedTags = latest.suggestedTags - tags.toSet(), rejectedTags = latest.rejectedTags - tags.toSet())
        }
        edit = false
    }
    if (delete) ConfirmDelete("Delete this memory?", "This removes Mewseum’s copy and album memberships.",
        { delete = false }, { delete = false; onDelete() })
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
        ToggleRow("Smart album", smart) { smart = it }
        if (smart) {
            ToggleRow("Favorites only", favorite) { favorite = it }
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

@Composable
internal fun Settings(model: MewseumModel, quiet: Boolean, enabled: Boolean, export: () -> Unit,
    restore: () -> Unit, dismiss: () -> Unit) {
    val download by model.ai.download.collectAsStateWithLifecycle(initialValue = emptyList())
    val indexing by model.ai.indexing.collectAsStateWithLifecycle(initialValue = emptyList())
    val installed by model.ai.installed.collectAsStateWithLifecycle(initialValue = false)
    var remove by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Settings") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Text("Your library", style = MaterialTheme.typography.titleLarge)
            OutlinedButton(export, Modifier.fillMaxWidth()) { Text("Export ZIP backup") }
            OutlinedButton(restore, Modifier.fillMaxWidth()) { Text("Restore ZIP backup") }
            HorizontalDivider()
            ToggleRow("Use a still Mimi", quiet, model::preferStill)
            HorizontalDivider()
            Text("Local intelligence", style = MaterialTheme.typography.titleLarge)
            Text("Find scenes and review suggested tags. The optional model runs on this phone.")
            Text("Model download: 88.4 MB")
            ToggleRow("Enable local intelligence", enabled, model::setAi)
            if (enabled) {
                val downloadWork = download.find { !it.state.isFinished } ?: download.firstOrNull()
                val indexWork = indexing.find { !it.state.isFinished } ?: indexing.firstOrNull()
                val active = if (!installed) downloadWork else indexWork
                val fraction = active?.progress?.getFloat("fraction", -1f) ?: -1f
                Text(when {
                    active?.state == WorkInfo.State.FAILED -> active.outputData.getString("message") ?: "Intelligence needs a retry."
                    !installed && active?.state == WorkInfo.State.RUNNING -> "Downloading public model files…"
                    !installed -> "Waiting for model download."
                    active?.state == WorkInfo.State.RUNNING -> "Indexing your library on this phone…"
                    else -> "Model installed. Search works offline."
                })
                if (fraction in 0f..1f && active?.state == WorkInfo.State.RUNNING) {
                    LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
                }
                if (active?.state == WorkInfo.State.FAILED) TextButton(model.ai::enqueue) { Text("Retry") }
            }
            if (installed) TextButton(onClick = { remove = true }) { Text("Remove intelligence files") }
        }
    }, confirmButton = { TextButton(dismiss) { Text("Done") } })
    if (remove) ConfirmDelete("Remove local intelligence?", "This removes the model and local visual index.",
        { remove = false }, { remove = false; model.removeAi() })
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
private fun ToggleRow(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
        value = checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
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
