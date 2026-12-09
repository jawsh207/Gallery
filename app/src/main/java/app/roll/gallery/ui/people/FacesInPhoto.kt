package app.roll.gallery.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.roll.gallery.R
import app.roll.gallery.data.Media
import app.roll.gallery.image.FaceCrop
import app.roll.gallery.recognition.FaceState
import app.roll.gallery.recognition.facesInPhoto
import app.roll.gallery.ui.GalleryViewModel
import coil3.compose.AsyncImage

/**
 * Every face found in [photo] (Gallery Plus), each cut out of the photo, with who it is: a
 * person, not in People yet, not a person, or a pet. Tapping one asks who it is; every face in a
 * photo can be tagged as a different person. Opened from the viewer's menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FacesInPhotoSheet(viewModel: GalleryViewModel, photo: Media, photosById: Map<Long, Media>, onDismiss: () -> Unit) {
    val faces by viewModel.faces.collectAsStateWithLifecycle()
    val people by viewModel.people.collectAsStateWithLifecycle()
    val edits by viewModel.peopleEdits.collectAsStateWithLifecycle()
    val here = remember(faces, people, edits, photo.id) { facesInPhoto(photo.id, faces, people, edits) }
    var choosing by remember { mutableStateOf<Int?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
            item {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)) {
                    Text(stringResource(R.string.people_in_photo), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.people_in_photo_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(here) { index, (face, state) ->
                Row(
                    Modifier.fillMaxWidth().clickable { choosing = index }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = FaceCrop(photo.uri, photo.modifiedAt, face.left, face.top, face.width, face.height),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp).clip(CircleShape),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        val title = when (state) {
                            is FaceState.InPerson -> state.person.name ?: stringResource(R.string.face_unnamed)
                            FaceState.NotAPerson -> stringResource(R.string.face_not_a_person)
                            FaceState.Animal -> stringResource(R.string.face_animal)
                            FaceState.Unsorted -> stringResource(R.string.face_unsorted)
                        }
                        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (state is FaceState.InPerson && state.tagged) {
                            Text(stringResource(R.string.face_tagged), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }

    choosing?.let { index ->
        val current = (here.getOrNull(index)?.second as? FaceState.InPerson)?.person
        PersonPicker(
            title = stringResource(R.string.face_who),
            people = people,
            photosById = photosById,
            exclude = current,
            withNotAPerson = true,
            withUntag = true,
            onPick = { pick ->
                choosing = null
                when (pick) {
                    is PersonPick.Existing -> viewModel.tagFace(photo.id, index, pick.person)
                    is PersonPick.New -> viewModel.tagFaceAsNew(photo.id, index, pick.name)
                    PersonPick.NotAPerson -> viewModel.markNotAPerson(photo.id, index)
                    PersonPick.Untag -> viewModel.untagFace(photo.id, index)
                }
            },
            onDismiss = { choosing = null },
        )
    }
}
