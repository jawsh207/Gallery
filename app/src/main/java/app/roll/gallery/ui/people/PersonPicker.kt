package app.roll.gallery.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.roll.gallery.R
import app.roll.gallery.data.Media
import app.roll.gallery.recognition.Person
import app.roll.gallery.ui.components.TextInputDialog

/** What was picked in [PersonPicker]. */
sealed interface PersonPick {
    /** Someone already in People. */
    data class Existing(val person: Person) : PersonPick
    /** Someone new, called [name] (may be blank). */
    data class New(val name: String) : PersonPick
    /** Not a person at all. */
    data object NotAPerson : PersonPick
    /** Take back any tag, and let the grouping decide. */
    data object Untag : PersonPick
}

/**
 * A sheet for choosing a person (Gallery Plus): "Someone new" (asks for a name), then everyone in
 * [people] apart from [exclude], with their pictures. [withNotAPerson] and [withUntag] add those
 * choices, for tagging a single face.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonPicker(
    title: String,
    people: List<Person>,
    photosById: Map<Long, Media>,
    onPick: (PersonPick) -> Unit,
    onDismiss: () -> Unit,
    exclude: Person? = null,
    withNotAPerson: Boolean = false,
    withUntag: Boolean = false,
) {
    var naming by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
            item {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp))
            }
            item { IconRow(Icons.Outlined.PersonAdd, stringResource(R.string.face_new_person)) { naming = true } }
            if (withNotAPerson) item { IconRow(Icons.Outlined.Block, stringResource(R.string.face_not_a_person)) { onPick(PersonPick.NotAPerson) } }
            if (withUntag) item { IconRow(Icons.Outlined.AutoAwesome, stringResource(R.string.face_untag)) { onPick(PersonPick.Untag) } }
            items(people.filter { it.key != exclude?.key }, key = { it.key }) { person ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(PersonPick.Existing(person)) }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PersonPicture(person, photosById[person.coverPhoto], Modifier.size(40.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(
                        person.name ?: stringResource(R.string.person_unnamed_count, person.photoIds.size),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (person.name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (naming) {
        TextInputDialog(
            title = stringResource(R.string.face_new_person),
            initial = "",
            confirmLabel = stringResource(R.string.save),
            fieldLabel = stringResource(R.string.person_name),
            onConfirm = { name ->
                naming = false
                onPick(PersonPick.New(name))
            },
            onDismiss = { naming = false },
        )
    }
}

/** A choice in [PersonPicker] that isn't a person: a round icon and a label. */
@Composable
private fun IconRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column { Text(label, style = MaterialTheme.typography.bodyLarge) }
    }
}
