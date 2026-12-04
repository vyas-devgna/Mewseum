package app.mewseum.core.design

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.mewseum.FloatingGalleryNavigation
import app.mewseum.MimiPlacement
import app.mewseum.MimiStage
import app.mewseum.GalleryTab

class DesignCatalogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            MewseumTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    DesignCatalog(dark, Modifier.safeDrawingPadding())
                }
            }
        }
    }
}

@Composable
internal fun DesignCatalog(dark: Boolean, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(true) }
    var unchecked by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(GalleryTab.Photos) }
    val colors = if (dark) twilight else daylight
    Column(modifier.fillMaxWidth().background(colors.groupedBackground).verticalScroll(rememberScrollState())
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScreenHeading("Design Catalog")
        ScreenHeading("Mewseum", branded = true)
        MuseumSearchField(query, { query = it })
        InsetGroup("Your museum") {
            ToggleRow("Smart features", checked, { checked = it }, Modifier.padding(horizontal = 16.dp))
            HorizontalDivider(color = colors.separator)
            ToggleRow("Keep Mimi still", unchecked, { unchecked = it }, Modifier.padding(horizontal = 16.dp))
            HorizontalDivider(color = colors.separator)
            GroupAction("Back up your museum") {}
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = {}) { Text("Add photos") }
            FilledTonalButton(onClick = {}) { Text("Make a sticker") }
            OutlinedButton(onClick = {}) { Text("Share") }
            TextButton(onClick = {}) { Text("Cancel") }
            SuggestionChip(onClick = {}, label = { Text("Window naps") })
            SelectionMark(Modifier.padding(9.dp))
        }
        val pet = remember { MimiPlacement() }
        Box {
            FloatingGalleryNavigation(tab, quiet = true, placement = pet) { tab = it }
            MimiStage(pet, tab, true, true, false, false, null, {}, Modifier.matchParentSize())
        }
        Text("Type", style = museumType.titleLarge)
        listOf("Large title" to museumType.headlineLarge, "Title 1" to museumType.headlineMedium,
            "Title 2" to museumType.titleLarge, "Title 3" to museumType.headlineSmall,
            "Headline" to museumType.titleMedium, "Body" to museumType.bodyLarge, "Callout" to museumType.titleSmall,
            "Subheadline" to museumType.bodyMedium, "Footnote" to museumType.bodySmall,
            "Caption 1" to museumType.labelMedium, "Caption 2" to museumType.labelSmall).forEach { (label, style) ->
            Text(label, style = style)
        }
        Text("Palette", style = museumType.titleLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            mapOf(
                "Label" to colors.label, "Secondary" to colors.secondaryLabel, "Tertiary" to colors.tertiaryLabel,
                "Background" to colors.systemBackground, "Surface" to colors.secondarySystemBackground,
                "Grouped" to colors.groupedBackground, "Separator" to colors.separator, "Fill" to colors.fill,
                "Tint" to colors.tint, "Destructive" to colors.destructive,
            ).forEach { (label, color) ->
                Surface(shape = museumShapes.small, color = colors.secondarySystemBackground, contentColor = colors.label) {
                    Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(22.dp).clip(Capsule).background(color))
                        Text(label, style = museumType.labelMedium)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(museumShapes.small, museumShapes.medium, museumShapes.large, Capsule).forEach { shape ->
                Box(Modifier.size(48.dp).clip(shape).background(colors.fill))
            }
        }
    }
}
