package app.roll.gallery.ui.collections

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.TextButton
import app.roll.gallery.data.tickedForTrash
import androidx.compose.runtime.saveable.rememberSaveable
import app.roll.gallery.data.stillThere
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.roll.gallery.R
import app.roll.gallery.data.DuplicateGroup
import app.roll.gallery.data.DuplicateKind
import app.roll.gallery.data.Library
import app.roll.gallery.data.formatBytes
import app.roll.gallery.image.thumbnail
import app.roll.gallery.ui.GalleryViewModel
import app.roll.gallery.ui.components.EmptyState
import app.roll.gallery.ui.components.currentLocale
import app.roll.gallery.ui.components.rememberTrash
import app.roll.gallery.ui.components.takenAtText
import coil3.compose.AsyncImage

/**
 * The duplicate finder: copies of the same photo, and near-identical shots taken moments apart.
 * It looks through every photo in the background (showing how far it's got), then lists each
 * group. Every exact copy but the suggested keeper is ticked; similar shots are only once asked for,
 * group by group. Tap a photo to tick or untick it;
 * the button moves everything ticked to the trash, where it can still be restored for 30 days.
 */
@Composable
fun DuplicatesScreen(viewModel: GalleryViewModel, library: Library, onBack: () -> Unit) {
    val scan by viewModel.duplicates.collectAsStateWithLifecycle()
    // Runs again whenever the library changes (after trashing, say); unchanged photos aren't re-read.
    LaunchedEffect(library) { viewModel.scanDuplicates(library) }
    val groups = remember(scan?.groups, library.items) {
        scan?.groups?.let { found -> stillThere(found, library.items.mapTo(HashSet()) { it.id }) }
    }
    // Only what was changed by hand is kept, by photo: looking again (after any change in the
    // library) works out the rest afresh but must never tick a photo someone chose to keep.
    var chosen by rememberSaveable { mutableStateOf(emptyMap<Long, Boolean>()) }
    val marked = remember(groups, chosen) {
        tickedForTrash(groups.orEmpty(), chosen)
    }
    val markedItems = groups.orEmpty().flatMap { it.items }.filter { it.id in marked }
    val trash = rememberTrash(viewModel)

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.duplicates)) }, navigationIcon = { BackButton(onBack) }) },
        bottomBar = {
            if (markedItems.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Button(
                        onClick = { trash(markedItems) },
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    ) {
                        Text(
                            pluralStringResource(
                                R.plurals.trash_duplicates, markedItems.size, markedItems.size,
                                formatBytes(markedItems.sumOf { it.sizeBytes }),
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        when {
            groups == null -> Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val current = scan
                val fraction = if (current == null || current.total == 0) 0f else current.done.toFloat() / current.total
                LinearWavyProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.duplicates_scanning, current?.done ?: 0, current?.total ?: 0),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            groups.isEmpty() -> EmptyState(
                Icons.Outlined.ContentCopy,
                stringResource(R.string.duplicates_none_title),
                stringResource(R.string.duplicates_none_body),
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "intro") {
                    Text(
                        stringResource(R.string.duplicates_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                items(groups, key = { g -> g.items.joinToString(",") { it.id.toString() } }) { group ->
                    GroupRow(
                        group, marked,
                        onToggle = { id -> chosen = chosen + (id to (id !in marked)) },
                        onTickRest = { chosen = chosen + group.items.associate { it.id to (it.id != group.keep.id) } },
                    )
                }
            }
        }
    }
}

/** One group: what kind it is and when, with a button to tick all but the best while none are, then its photos side by side. */
@Composable
private fun GroupRow(group: DuplicateGroup, marked: Set<Long>, onToggle: (Long) -> Unit, onTickRest: () -> Unit) {
    val untouched = group.items.none { it.id in marked }
    val (date, _) = takenAtText(group.items.first().takenAt, currentLocale())
    Column {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (group.kind == DuplicateKind.Exact) R.string.duplicates_exact else R.string.duplicates_similar) + " · " + date,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            if (untouched) TextButton(onClick = onTickRest) { Text(stringResource(R.string.duplicates_tick_rest)) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(group.items, key = { it.id }) { media ->
                val isMarked = media.id in marked
                Box(
                    Modifier
                        .size(112.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onToggle(media.id) },
                ) {
                    AsyncImage(
                        model = media.thumbnail(),
                        contentDescription = stringResource(R.string.photo),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                    if (isMarked) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = stringResource(R.string.duplicates_marked),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .background(MaterialTheme.colorScheme.onPrimary, CircleShape),
                        )
                    } else if (!untouched || media.id == group.keep.id) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                        ) {
                            Text(
                                stringResource(if (untouched) R.string.duplicates_best else R.string.duplicates_keep),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
