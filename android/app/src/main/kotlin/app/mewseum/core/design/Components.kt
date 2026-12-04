package app.mewseum.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ScreenHeading(title: String, modifier: Modifier = Modifier, branded: Boolean = false) {
    Text(
        title, modifier,
        style = if (branded) wordmark else MaterialTheme.typography.headlineLarge,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun MuseumSearchField(query: String, change: (String) -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        query, change, modifier.fillMaxWidth(), singleLine = true, shape = Capsule,
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        label = { Text("Search photos", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        trailingIcon = if (query.isBlank()) null else ({
            IconButton(onClick = { change("") }) { Icon(Icons.Default.Close, "Clear search") }
        }),
    )
}

@Composable
internal fun InsetGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun GroupAction(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    checked: Boolean,
    change: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val position by animateDpAsState(if (checked) 20.dp else 0.dp, MuseumSpring.Snappy.spec(), label = "Toggle")
    val track by animateColorAsState(if (checked) colors.primary else colors.outline,
        MuseumSpring.Snappy.spec(), label = "Toggle color")
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (thumbnail != null) { thumbnail(); Spacer(Modifier.width(10.dp)) }
        Text(label, Modifier.weight(1f).padding(end = 12.dp))
        Box(Modifier.size(width = 51.dp, height = 31.dp).clip(Capsule).background(track).padding(3.dp)) {
            Box(Modifier.offset(x = position).size(25.dp).clip(Capsule).background(Color.White))
        }
    }
}

@Composable
internal fun SelectionMark(modifier: Modifier = Modifier) {
    Surface(modifier.size(26.dp), shape = Capsule, color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary) {
        Icon(Icons.Default.Check, "Selected", Modifier.padding(4.dp))
    }
}
