package app.roll.gallery.ui.viewer

import app.roll.gallery.data.canSetDate
import app.roll.gallery.data.isName
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.LoadingIndicator
import app.roll.gallery.recognition.findPerson
import app.roll.gallery.data.isDescriptionQuery
import android.app.Activity
import android.app.WallpaperManager
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.roll.gallery.ui.locked.DeleteLockedDialog
import app.roll.gallery.ui.locked.SecureWindow
import app.roll.gallery.ui.locked.rememberMoveToLocked
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.runtime.produceState
import app.roll.gallery.data.MotionVideo
import app.roll.gallery.data.Media
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.Slideshow
import kotlinx.coroutines.delay
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.TextButton
import app.roll.gallery.ui.collections.AddToAlbumSheet
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.roll.gallery.R
import app.roll.gallery.ui.people.FacesInPhotoSheet
import androidx.compose.material.icons.outlined.Face
import app.roll.gallery.data.Library
import app.roll.gallery.data.MediaSet
import app.roll.gallery.data.itemsIn
import app.roll.gallery.ui.GalleryViewModel
import app.roll.gallery.ui.components.BarAction
import app.roll.gallery.ui.components.currentLocale
import app.roll.gallery.ui.components.rememberSearchWords
import app.roll.gallery.ui.components.takenAtText
import app.roll.gallery.ui.libraryActions
import app.roll.gallery.ui.theme.GalleryTheme
import app.roll.gallery.ui.trashActions
import app.roll.gallery.ui.components.rememberRequestLauncher
import androidx.compose.material.icons.outlined.Info
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Photos and videos one at a time, full screen on black. Swipe sideways through the rest of
 * [set], tap to show or hide the controls (and Android's status and navigation bars), pinch or
 * double-tap to zoom, drag down to close and drag up for details. The bottom bar has the same
 * actions as a selection: share, favorite and trash, or restore and delete inside the trash;
 * the top bar's menu has Slideshow, Add to album, Move to Locked folder, Edit date & time,
 * Use as album cover (when opened from an album), Text in photo (when text was
 * read in it) and, for photos, Set as wallpaper. A slideshow
 * starts straight away when [slideshowAtStart] (opening a memory). A motion photo's video plays
 * once when it comes up, and again from the Motion chip under the top bar. Edit opens [onEdit]
 * (the photo or video editor). In the Locked folder the actions are Move out and Delete instead, screenshots
 * are blocked, and the viewer closes if the folder locks.
 * [onCurrentChange] reports the item on screen so the back stack reopens it after a restart.
 */
@Composable
fun ViewerScreen(
    viewModel: GalleryViewModel,
    library: Library,
    set: MediaSet,
    startId: Long,
    onCurrentChange: (Long) -> Unit,
    onBack: () -> Unit,
    slideshowAtStart: Boolean = false,
    onEdit: (Media) -> Unit = {},
) {
    // The Locked folder's items only show while it's unlocked; leaving the app locks it, and
    // coming back closes the viewer.
    val unlocked by viewModel.unlocked.collectAsStateWithLifecycle()
    if (set == MediaSet.Locked) {
        SecureWindow()
        if (!unlocked) {
            LaunchedEffect(Unit) { onBack() }
            return
        }
    }
    val words = rememberSearchWords()
    val locale = currentLocale()
    val photoText by viewModel.searchText.collectAsStateWithLifecycle()
    val people by viewModel.people.collectAsStateWithLifecycle()
    val descriptionMatches by viewModel.descriptionMatches.collectAsStateWithLifecycle()
    val things by viewModel.things.collectAsStateWithLifecycle()
    val items = remember(library, set, words, locale, photoText, people, descriptionMatches, things) {
        library.itemsIn(
            set, words, locale,
            photoText = { photoText[it] },
            personPhotos = { key -> findPerson(people, key)?.photoIds.orEmpty() },
            thingPhotos = { name -> things.entries.firstOrNull { it.key.name == name }?.value.orEmpty() },
            descriptionMatches = { q -> if (descriptionMatches.first == q.trim()) descriptionMatches.second else emptySet() },
        )
    }
    // What a person, a Thing or a search holds comes from what was found in the photos, which is
    // still being read when Android brings the app back to this screen after stopping it.
    val peopleReady by viewModel.peopleReady.collectAsStateWithLifecycle()
    val thingsReady by viewModel.thingsReady.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.wantRecognition() }
    if (set is MediaSet.Search) {
        LaunchedEffect(set.query, peopleReady, people) {
            // Left out for a name, as in the search itself.
            val named = isName(set.query, library.albums.map { it.name }, people.mapNotNull { it.name }, locale)
            if (peopleReady) viewModel.searchDescriptions(set.query, !named && isDescriptionQuery(set.query, words, locale))
        }
    }
    // Once the photo that was opened is among them there's nothing to wait for: the rest join it.
    var ready by remember { mutableStateOf(false) }
    if (!ready) {
        ready = items.any { it.id == startId } || when (set) {
            is MediaSet.Person -> peopleReady
            is MediaSet.Thing -> thingsReady
            is MediaSet.Search -> peopleReady && descriptionMatches.first == set.query.trim()
            else -> true
        }
    }
    if (!ready) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { LoadingIndicator() }
        return
    }
    if (items.isEmpty()) {
        // The last item was trashed or deleted.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val startIndex = remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIndex) { items.size }
    val current = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    LaunchedEffect(pager.settledPage, items) {
        items.getOrNull(pager.settledPage)?.let { onCurrentChange(it.id) }
    }

    var slideshow by rememberSaveable { mutableStateOf(slideshowAtStart) }
    var controls by rememberSaveable { mutableStateOf(!slideshowAtStart) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    SystemBarsVisible(controls)
    // The video on screen, once it has played to its end or turned out not to play.
    var finishedVideo by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(pager.settledPage) { finishedVideo = null }
    // Slideshow: a new photo every few seconds, and videos played to their end, controls hidden
    // and the screen kept on; it ends at the last photo or with a tap.
    LaunchedEffect(slideshow, pager.settledPage) {
        if (!slideshow) return@LaunchedEffect
        controls = false
        val shown = items.getOrNull(pager.settledPage)
        if (shown?.isVideo == true) snapshotFlow { finishedVideo }.first { it == shown.id } else delay(SLIDE_MILLIS)
        if (pager.settledPage < items.lastIndex) {
            pager.animateScrollToPage(pager.settledPage + 1, animationSpec = tween(700))
        } else {
            slideshow = false
            controls = true
        }
    }
    KeepScreenOn(slideshow)
    // A video stops when Gallery leaves the screen, and a slideshow waiting for it would be stuck.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (slideshow && current.isVideo) {
            slideshow = false
            controls = true
        }
    }
    val onTap: () -> Unit = {
        if (slideshow) {
            slideshow = false
            controls = true
        } else {
            controls = !controls
        }
    }

    // Drag up or down: the page follows the finger and the black fades; far enough down closes.
    val scope = rememberCoroutineScope()
    var dragY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val closeAt = with(density) { 120.dp.toPx() }
    val infoAt = with(density) { 80.dp.toPx() }
    val onDrag: (Float) -> Unit = { dragY += it }
    val onDragEnd: () -> Unit = {
        when {
            dragY > closeAt -> onBack()
            dragY < -infoAt -> showInfo = true
        }
        val from = dragY
        scope.launch { animate(from, 0f) { value, _ -> dragY = value } }
    }

    val editAction = BarAction(Icons.Outlined.Edit, stringResource(R.string.edit)) { onEdit(current) }
    var confirmDeleteLocked by remember { mutableStateOf(false) }
    val moveToLocked = rememberMoveToLocked(viewModel)
    val actions = if (set == MediaSet.Locked) {
        listOf(
            BarAction(Icons.Outlined.LockOpen, stringResource(R.string.locked_move_out)) { viewModel.unlockItems(listOf(current)) },
            BarAction(Icons.Outlined.Delete, stringResource(R.string.delete_forever)) { confirmDeleteLocked = true },
        )
    } else if (set == MediaSet.Trash) {
        trashActions(viewModel, listOf(current)) {}
    } else {
        val basic = libraryActions(viewModel, library, listOf(current), onDone = {}, withAlbum = false)
        // Edit sits next to Share; for a video it opens the video editor.
        if (current.externalUri != null) basic else listOf(basic.first(), editAction) + basic.drop(1)
    }

    // Motion photos: the video plays once when the photo comes up, and again from the chip.
    val motion by produceState<MotionVideo?>(null, current.id) { value = viewModel.motionVideo(current) }
    var playMotion by remember(current.id) { mutableStateOf(true) }
    var addingToAlbum by remember { mutableStateOf(false) }
    var wallpaper by remember { mutableStateOf(false) }
    var editingDate by remember { mutableStateOf(false) }
    var showingText by remember { mutableStateOf(false) }
    // The faces found in this photo, to tag. Never in the Locked folder or trash.
    var showingFaces by remember { mutableStateOf(false) }
    val faces by viewModel.faces.collectAsStateWithLifecycle()
    val hasFaces = set != MediaSet.Locked && set != MediaSet.Trash && !current.isVideo && faces[current.id]?.faces?.isNotEmpty() == true
    val textAsRead by viewModel.textAsRead.collectAsStateWithLifecycle()
    val textHere = textAsRead[current.id]
    // With the photo it's for, as another may be on screen by the time Android has asked.
    var newDate by remember { mutableStateOf<Pair<Media, Long>?>(null) }
    // Changing the date needs write access to the file, asked for once the new date is picked.
    val dateRequest = rememberRequestLauncher { agreed ->
        newDate?.let { (photo, date) -> if (agreed) viewModel.setTakenAt(photo, date) }
        newDate = null
    }
    val menu = buildList {
        if (items.size > 1) add(BarAction(Icons.Outlined.Slideshow, stringResource(R.string.slideshow)) { slideshow = true })
        val shared = set != MediaSet.Trash && set != MediaSet.Locked
        if (shared) add(BarAction(Icons.Outlined.LibraryAdd, stringResource(R.string.add_to_album)) { addingToAlbum = true })
        if (shared) add(BarAction(Icons.Outlined.Lock, stringResource(R.string.locked_move_in)) { moveToLocked(listOf(current)) })
        if (shared && !current.isVideo) {
            add(BarAction(Icons.Outlined.Wallpaper, stringResource(R.string.set_wallpaper)) { wallpaper = true })
        }
        if (textHere != null) {
            add(BarAction(Icons.AutoMirrored.Outlined.TextSnippet, stringResource(R.string.photo_text)) { showingText = true })
        }
        if (hasFaces) add(BarAction(Icons.Outlined.Face, stringResource(R.string.people_in_photo)) { showingFaces = true })
        if (set is MediaSet.Album) {
            add(BarAction(Icons.Outlined.PhotoAlbum, stringResource(R.string.album_use_as_cover)) { viewModel.setAlbumCover(current) })
        }
        // Left out for a GIF, say, which has nowhere to put a date.
        if (shared && current.externalUri == null && canSetDate(current.mimeType)) {
            add(BarAction(Icons.Outlined.EditCalendar, stringResource(R.string.edit_date)) { editingDate = true })
        }
    }

    GalleryTheme(darkTheme = true) {
        val fade = (1f - abs(dragY) / (closeAt * 4)).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = fade))) {
            HorizontalPager(
                state = pager,
                key = { items[it].id },
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize().graphicsLayer { translationY = dragY },
            ) { page ->
                val media = items[page]
                if (media.isVideo) {
                    VideoPage(
                        media = media,
                        active = page == pager.settledPage,
                        controlsVisible = controls,
                        gestures = Modifier.viewerGestures(null, onTap, onDrag, onDragEnd),
                        mustPlay = slideshow,
                        onFinished = { finishedVideo = media.id },
                    )
                } else {
                    val zoom = remember(media.id) {
                        ZoomState(if (media.height > 0) media.width.toFloat() / media.height else 0f)
                    }
                    val isCurrent = page == pager.settledPage && media.id == current.id
                    PhotoPage(
                        media = media,
                        zoom = zoom,
                        gestures = Modifier.viewerGestures(zoom, onTap, onDrag, onDragEnd),
                        motion = if (isCurrent) motion else null,
                        playMotion = isCurrent && playMotion && !slideshow,
                        onMotionEnd = { playMotion = false },
                    )
                }
            }

            AnimatedVisibility(
                visible = controls && dragY == 0f,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TopControls(current.takenAt, onBack, menu)
                    if (motion != null && !current.isVideo) {
                        AssistChip(
                            onClick = { playMotion = true },
                            label = { Text(stringResource(R.string.motion)) },
                            leadingIcon = { Icon(Icons.Outlined.MotionPhotosOn, contentDescription = null) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = Color.Black.copy(alpha = 0.4f),
                                labelColor = Color.White,
                                leadingIconContentColor = Color.White,
                            ),
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = controls && dragY == 0f,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                BottomControls(actions + BarAction(Icons.Outlined.Info, stringResource(R.string.info)) { showInfo = true })
            }
        }
        if (showInfo) InfoSheet(current, viewModel) { showInfo = false }
        if (addingToAlbum) {
            AddToAlbumSheet(viewModel, library, listOf(current), onDismiss = { addingToAlbum = false }, onDone = { addingToAlbum = false })
        }
        if (showingText && textHere != null) PhotoTextDialog(textHere) { showingText = false }
        if (showingFaces && hasFaces) {
            FacesInPhotoSheet(viewModel, current, remember(library.items) { library.items.associateBy { it.id } }) { showingFaces = false }
        }
        if (editingDate) {
            EditDateDialog(
                takenAt = current.takenAt,
                onPick = { millis ->
                    editingDate = false
                    newDate = current to millis
                    dateRequest(viewModel.writeRequest(listOf(current)))
                },
                onDismiss = { editingDate = false },
            )
        }
        if (wallpaper) {
            WallpaperDialog(
                onPick = { which ->
                    wallpaper = false
                    viewModel.setWallpaper(current, which)
                },
                onDismiss = { wallpaper = false },
            )
        }
        if (confirmDeleteLocked) {
            DeleteLockedDialog(
                count = 1,
                onConfirm = {
                    confirmDeleteLocked = false
                    viewModel.deleteLocked(listOf(current))
                },
                onDismiss = { confirmDeleteLocked = false },
            )
        }
    }
}

/**
 * The back arrow, when the item was taken (left out if [takenAt] is null, as it's not known), and a menu of less-used actions ([menu], left out
 * when empty), over a fade so they read on bright photos.
 */
@Composable
internal fun TopControls(takenAt: Long?, onBack: () -> Unit, menu: List<BarAction> = emptyList()) {
    val taken = takenAt?.let { takenAtText(it, currentLocale()) }
    Row(
        Modifier
            .fillMaxWidth()
            // A dark band behind the controls that fades out below them, so they read on any photo.
            .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.6f to Color.Black.copy(alpha = 0.5f), 1f to Color.Transparent))
            .statusBarsPadding()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back), tint = Color.White)
        }
        Column(Modifier.padding(start = 4.dp).weight(1f)) {
            if (taken != null) {
                Text(taken.first, color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(taken.second, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (menu.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.more_options), tint = Color.White)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (item in menu) {
                        DropdownMenuItem(
                            text = { Text(item.label) },
                            leadingIcon = { Icon(item.icon, contentDescription = null) },
                            onClick = {
                                open = false
                                item.onClick()
                            },
                        )
                    }
                }
            }
        }
    }
}

/** How long each photo stays on screen in a slideshow. */
private const val SLIDE_MILLIS = 4_000L

/** Keeps the screen from turning off while [on] (during a slideshow). */
@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** Asks where a photo should become the wallpaper: home screen, lock screen or both. */
@Composable
internal fun WallpaperDialog(onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_wallpaper)) },
        text = {
            Column {
                for ((label, which) in listOf(
                    R.string.wallpaper_home to WallpaperManager.FLAG_SYSTEM,
                    R.string.wallpaper_lock to WallpaperManager.FLAG_LOCK,
                    R.string.wallpaper_both to (WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK),
                )) {
                    TextButton(onClick = { onPick(which) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The row of actions along the bottom. */
@Composable
internal fun BottomControls(actions: List<BarAction>) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color.Black.copy(alpha = 0.5f), 1f to Color.Black.copy(alpha = 0.75f)))
            .padding(top = 28.dp)
            .navigationBarsPadding()
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (action in actions) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = action.onClick) { Icon(action.icon, contentDescription = action.label, tint = Color.White) }
                Text(
                    action.label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

/**
 * Shows or hides Android's status and navigation bars with the viewer's controls (a swipe from
 * the edge brings them back briefly), with light icons over the black, for the viewer and the
 * editors. Everything is put back when they close.
 */
@Composable
internal fun SystemBarsVisible(visible: Boolean) {
    val view = LocalView.current
    val window = (LocalContext.current as? Activity)?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    val dark = isSystemInDarkTheme()
    val darkNow by rememberUpdatedState(dark)
    // Again when light or dark mode changes, as the activity then sets the bars to match.
    LaunchedEffect(controller, dark) {
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }
    DisposableEffect(controller) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = !darkNow
            controller.isAppearanceLightNavigationBars = !darkNow
        }
    }
    LaunchedEffect(controller, visible) {
        if (visible) controller.show(WindowInsetsCompat.Type.systemBars()) else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
