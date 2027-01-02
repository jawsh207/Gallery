package app.roll.gallery.ui.editor

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.roll.gallery.ui.components.CompactText
import androidx.compose.runtime.saveable.Saver
import app.roll.gallery.data.encodeEdits
import app.roll.gallery.data.decodeEdits
import app.roll.gallery.data.Replacing
import app.roll.gallery.data.nextTurn
import androidx.compose.ui.input.pointer.PointerEventPass
import app.roll.gallery.ui.viewer.SystemBarsVisible
import android.net.Uri
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import app.roll.gallery.data.applyTones
import app.roll.gallery.data.autoEnhance
import app.roll.gallery.data.measure
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Vignette
import androidx.compose.material.icons.outlined.Details
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.roll.gallery.R
import app.roll.gallery.data.Adjustments
import app.roll.gallery.data.CropAspect
import app.roll.gallery.data.CropRect
import app.roll.gallery.data.Edits
import app.roll.gallery.data.Filter
import app.roll.gallery.data.Media
import app.roll.gallery.data.MAX_STRAIGHTEN
import androidx.compose.material.icons.outlined.Straighten
import app.roll.gallery.data.colorMatrix
import app.roll.gallery.data.filterMatrix
import app.roll.gallery.data.fitAspect
import app.roll.gallery.data.turnBitmap
import app.roll.gallery.ui.GalleryViewModel
import app.roll.gallery.ui.components.rememberRequestLauncher
import app.roll.gallery.ui.theme.GalleryTheme
import kotlin.math.roundToInt

/** The editor's three sets of tools. */
private enum class EditTab { Crop, Adjust, Filters, Markup }

/**
 * The adjustments the Adjust tab offers, each with how to read and change it; [from] is the
 * slider's low end: -1 for two-way adjustments, 0 for those that only add.
 */
private enum class Adjustment(val label: Int, val icon: ImageVector, val from: Float = -1f) {
    Brightness(R.string.edit_brightness, Icons.Outlined.LightMode),
    Contrast(R.string.edit_contrast, Icons.Outlined.Contrast),
    Saturation(R.string.edit_saturation, Icons.Outlined.Palette),
    Warmth(R.string.edit_warmth, Icons.Outlined.Thermostat),
    Highlights(R.string.edit_highlights, Icons.Outlined.WbSunny),
    Shadows(R.string.edit_shadows, Icons.Outlined.DarkMode),
    Vignette(R.string.edit_vignette, Icons.Outlined.Vignette, from = 0f),
    Sharpen(R.string.edit_sharpen, Icons.Outlined.Details, from = 0f),
    ;

    fun read(a: Adjustments): Float = when (this) {
        Brightness -> a.brightness
        Contrast -> a.contrast
        Saturation -> a.saturation
        Warmth -> a.warmth
        Highlights -> a.highlights
        Shadows -> a.shadows
        Vignette -> a.vignette
        Sharpen -> a.sharpen
    }

    fun write(a: Adjustments, value: Float): Adjustments = when (this) {
        Brightness -> a.copy(brightness = value)
        Contrast -> a.copy(contrast = value)
        Saturation -> a.copy(saturation = value)
        Warmth -> a.copy(warmth = value)
        Highlights -> a.copy(highlights = value)
        Shadows -> a.copy(shadows = value)
        Vignette -> a.copy(vignette = value)
        Sharpen -> a.copy(sharpen = value)
    }
}

/** The colour filter Compose draws with for [matrix]. */
private fun colorFilterOf(matrix: FloatArray): ColorFilter = ColorFilter.colorMatrix(ColorMatrix(matrix))

/**
 * The photo editor: crop (with fixed shapes), straighten, turn, mirror; one-tap Enhance,
 * brightness, contrast, saturation, warmth, highlights, shadows, vignette and sharpening;
 * filters and moods; and Markup (pen, highlighter and text), previewed live on a screen-sized copy. Hold the photo to see the
 * original. Opened from Create → Moods ([moods]) it starts on the looks, scrolled to the moods.
 * Save writes over the original (after Android's write confirmation) when nothing in it would be
 * lost by that (see [GalleryViewModel.replacing]), or Save as copy keeps the original and adds an
 * "-edited" file beside it. An HDR photo would lose its HDR, so there the copy comes first and
 * replacing the original asks again. Nothing is changed
 * until then; leaving with unsaved edits asks first. A photo another app handed over (a
 * screenshot's Edit, or a share) is saved over only if that app allowed it
 * ([canWriteHandedOver]); otherwise as a copy, in Pictures/Edited. [onSaved] gets where the edit
 * was saved, in place of [onClose].
 */
@Composable
fun EditorScreen(
    viewModel: GalleryViewModel,
    media: Media,
    onClose: () -> Unit,
    moods: Boolean = false,
    canWriteHandedOver: Boolean = false,
    onSaved: (Uri) -> Unit = { onClose() },
) {
    var cantOpen by remember(media.id) { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, media.id) {
        value = viewModel.editPreview(media)
        cantOpen = value == null
    }
    // Kept if Android closes Gallery while it's away, or starts this screen over.
    var edits by rememberSaveable(media.id, stateSaver = EditsSaver) { mutableStateOf(Edits()) }
    var tab by rememberSaveable { mutableStateOf(if (moods) EditTab.Filters else EditTab.Crop) }
    var adjustment by rememberSaveable { mutableStateOf(Adjustment.Brightness) }
    var comparing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var saveMenu by remember { mutableStateOf(false) }

    var markTool by rememberSaveable { mutableStateOf(MarkTool.Pen) }
    var markColor by remember { mutableStateOf(MarkColor.Red.color) }

    val source = preview
    // Highlights, shadows and sharpening change each pixel, so they're worked out in the
    // background on the preview copy; the last result stays up until the next is ready.
    val a = edits.adjustments
    var toned by remember(source) { mutableStateOf(source) }
    LaunchedEffect(source, a.highlights, a.shadows, a.sharpen) {
        val original = source ?: return@LaunchedEffect
        delay(40)
        val job = coroutineContext.job
        toned = withContext(Dispatchers.Default) { applyTones(original, a) { job.isActive } }
    }
    // Turning makes a new picture too. The one shown is kept with what it was made from, so a
    // turn that [turnTo] has already drawn isn't drawn again.
    var turned by remember(media.id) { mutableStateOf<ImageBitmap?>(null) }
    var turnedFrom by remember(media.id) { mutableStateOf<Turned?>(null) }
    LaunchedEffect(toned, edits.quarterTurns, edits.flipped) {
        val from = Turned(toned ?: return@LaunchedEffect, edits.quarterTurns, edits.flipped)
        if (from == turnedFrom) return@LaunchedEffect
        turned = from.draw()
        turnedFrom = from
    }
    // The photo without highlights, shadows and sharpening, turned the same way, to compare with.
    // Only made once it's wanted.
    var untouched by remember(source, edits.quarterTurns, edits.flipped) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(comparing, source, edits.quarterTurns, edits.flipped) {
        if (comparing && untouched == null && source != null) untouched = Turned(source, edits.quarterTurns, edits.flipped).draw()
    }
    val scope = rememberCoroutineScope()
    var turning by remember { mutableStateOf(false) }
    // Draws the photo turned as [change] leaves it, and only then makes the change, so the new
    // crop never shows over the picture from before.
    fun turnTo(change: (Edits, ImageBitmap) -> Edits, quarterTurns: Int, flipped: Boolean) {
        if (turning) return
        val from = Turned(toned ?: return, quarterTurns, flipped)
        turning = true
        scope.launch {
            val image = from.draw()
            turned = image
            turnedFrom = from
            edits = change(edits, image).copy(quarterTurns = quarterTurns, flipped = flipped)
            turning = false
        }
    }
    val filter = remember(edits.filter, edits.adjustments) { colorFilterOf(colorMatrix(edits)) }
    val tiny: ImageBitmap? = remember(source) {
        source?.let { b ->
            val side = 160f / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * side).roundToInt().coerceAtLeast(1), (b.height * side).roundToInt().coerceAtLeast(1), true).asImageBitmap()
        }
    }
    /** The crop for [aspect] on the photo as currently turned. */
    fun cropFor(aspect: CropAspect, image: ImageBitmap?): CropRect {
        image ?: return CropRect()
        val ratio = if (aspect == CropAspect.Original) image.width.toFloat() / image.height else aspect.ratio
        return fitAspect(ratio, image.width, image.height)
    }

    val finishSave: (Boolean) -> Unit = { asCopy ->
        saving = true
        viewModel.saveEdits(media, edits, asCopy) { uri ->
            saving = false
            if (uri != null) onSaved(uri)
        }
    }
    val writeAccess = rememberRequestLauncher { agreed -> if (agreed) finishSave(false) }
    // A photo another app handed over can be saved over only if that app allowed it; it isn't
    // in the media store's own list, so there's no write request to ask with.
    val handedOver = media.externalUri != null
    val replacing by produceState(Replacing.Never, media.id) { value = viewModel.replacing(media) }
    val overwrite = replacing != Replacing.Never && (!handedOver || canWriteHandedOver)
    val saveOver: () -> Unit = { if (handedOver) finishSave(false) else writeAccess(viewModel.writeRequest(listOf(media))) }
    var confirmNoHdr by remember { mutableStateOf(false) }
    // Not while saving: it goes on to the end, so leaving then couldn't discard anything.
    val leave: () -> Unit = {
        when {
            saving -> Unit
            edits.isUnchanged -> onClose()
            else -> confirmLeave = true
        }
    }
    val beside = controlsBeside()
    SystemBarsVisible(true)
    BackHandler(onBack = leave)

    GalleryTheme(darkTheme = true) {
        val picture: @Composable (Modifier) -> Unit = { place ->
            Box(place, contentAlignment = Alignment.Center) {
                val image = turned
                when {
                    cantOpen -> Text(stringResource(R.string.edit_cant_open), color = Color.White)
                    image == null -> LoadingIndicator()
                    tab == EditTab.Crop -> CropView(
                        image = image,
                        edits = edits,
                        ratio = if (edits.aspect == CropAspect.Original) image.width.toFloat() / image.height else edits.aspect.ratio,
                        filter = filter,
                        onChange = { edits = edits.copy(crop = it) },
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                    )
                    tab == EditTab.Markup -> MarkupView(
                        image = image,
                        edits = edits,
                        filter = filter,
                        tool = markTool,
                        color = markColor,
                        onAdd = { edits = edits.copy(markup = edits.markup + it) },
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                    )
                    else -> EditedImage(
                        image = untouched.takeIf { comparing } ?: image,
                        edits = edits,
                        filter = if (comparing) null else filter,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                            .pointerInput(Unit) {
                                detectTapGestures(onPress = {
                                    comparing = true
                                    tryAwaitRelease()
                                    comparing = false
                                })
                            },
                    )
                }
            }
        }
        val tools: @Composable () -> Unit = {
            Box(Modifier.fillMaxWidth().height(176.dp), contentAlignment = Alignment.Center) {
                when (tab) {
                    EditTab.Crop -> CropTools(
                        aspect = edits.aspect,
                        straighten = edits.straighten,
                        onStraighten = { edits = edits.copy(straighten = it) },
                        onTurn = {
                            // The photo's sides swap, so the crop starts again from the chosen shape.
                            turnTo({ now, image -> now.copy(crop = cropFor(now.aspect, image)) }, nextTurn(edits.quarterTurns, edits.flipped), edits.flipped)
                        },
                        onFlip = {
                            turnTo({ now, _ ->
                                val c = now.crop
                                // Mirroring also mirrors the tilt.
                                now.copy(straighten = -now.straighten, crop = CropRect(1f - c.right, c.top, 1f - c.left, c.bottom))
                            }, edits.quarterTurns, !edits.flipped)
                        },
                        onAspect = { aspect -> edits = edits.copy(aspect = aspect, crop = cropFor(aspect, turned)) },
                        onReset = {
                            turnTo({ now, _ -> now.copy(straighten = 0f, crop = CropRect(), aspect = CropAspect.Free) }, 0, false)
                        },
                    )
                    EditTab.Adjust -> AdjustTools(
                        selected = adjustment,
                        adjustments = edits.adjustments,
                        onSelect = { adjustment = it },
                        onChange = { edits = edits.copy(adjustments = it) },
                        onEnhance = {
                            source?.let { photo ->
                                scope.launch {
                                    val auto = withContext(Dispatchers.Default) {
                                        val (histogram, saturation) = measure(photo)
                                        autoEnhance(histogram, saturation)
                                    }
                                    // Enhance sets the tone and colour; vignette and sharpening are left as they were.
                                    val now = edits.adjustments
                                    edits = edits.copy(adjustments = auto.copy(vignette = now.vignette, sharpen = now.sharpen, warmth = now.warmth))
                                }
                            }
                        },
                    )
                    EditTab.Markup -> MarkupTools(
                        tool = markTool,
                        color = markColor,
                        hasMarks = edits.markup.isNotEmpty(),
                        onTool = { markTool = it },
                        onColor = { markColor = it },
                        onUndo = { edits = edits.copy(markup = edits.markup.dropLast(1)) },
                        onClear = { edits = edits.copy(markup = emptyList()) },
                    )
                    EditTab.Filters -> FilterTools(tiny, edits.filter, moods) { edits = edits.copy(filter = it) }
                }
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                EditTab.entries.forEachIndexed { index, entry ->
                    SegmentedButton(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        shape = SegmentedButtonDefaults.itemShape(index, EditTab.entries.size),
                    ) {
                        CompactText(
                            stringResource(
                                when (entry) {
                                    EditTab.Crop -> R.string.edit_crop
                                    EditTab.Adjust -> R.string.edit_adjust
                                    EditTab.Filters -> R.string.edit_filters
                                    EditTab.Markup -> R.string.edit_markup
                                },
                            ),
                        )
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize().background(Color.Black).displayCutoutPadding().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = leave, enabled = !saving) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel), tint = Color.White) }
                Spacer(Modifier.weight(1f))
                Box {
                    Button(
                        onClick = { if (overwrite) saveMenu = true else finishSave(true) },
                        enabled = !edits.isUnchanged && !saving && source != null,
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text(stringResource(if (overwrite) R.string.save else R.string.save_copy)) }
                    DropdownMenu(expanded = saveMenu, onDismissRequest = { saveMenu = false }) {
                        val hdr = replacing == Replacing.LosesHdr
                        if (!hdr) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.save)) },
                                onClick = {
                                    saveMenu = false
                                    saveOver()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.save_copy)) },
                            onClick = {
                                saveMenu = false
                                finishSave(true)
                            },
                        )
                        if (hdr) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.save_over)) },
                                onClick = {
                                    saveMenu = false
                                    confirmNoHdr = true
                                },
                            )
                        }
                    }
                }
            }

            if (beside) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    picture(Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.width(CONTROLS_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                    ) { tools() }
                }
            } else {
                picture(Modifier.weight(1f).fillMaxWidth())
                tools()
            }
        }

        if (saving) {
            // Over everything, and taking every touch, so nothing changes under the save.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                    },
                contentAlignment = Alignment.Center,
            ) { LoadingIndicator() }
        }
        if (confirmNoHdr) {
            AlertDialog(
                onDismissRequest = { confirmNoHdr = false },
                title = { Text(stringResource(R.string.save_no_hdr_title)) },
                text = { Text(stringResource(R.string.save_no_hdr_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmNoHdr = false
                        saveOver()
                    }) { Text(stringResource(R.string.replace)) }
                },
                dismissButton = { TextButton(onClick = { confirmNoHdr = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        if (confirmLeave) {
            AlertDialog(
                onDismissRequest = { confirmLeave = false },
                title = { Text(stringResource(R.string.edit_discard_title)) },
                text = { Text(stringResource(R.string.edit_discard_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmLeave = false
                        onClose()
                    }) { Text(stringResource(R.string.discard)) }
                },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.keep_editing)) } },
            )
        }
    }
}

/** Keeps edits with the screen's saved state (see [encodeEdits]). */
private val EditsSaver = Saver<Edits, ByteArray>(save = { encodeEdits(it) }, restore = { decodeEdits(it) })

/** A preview [bitmap] and how it's to be turned and mirrored. */
private data class Turned(val bitmap: Bitmap, val quarterTurns: Int, val flipped: Boolean) {
    /** The turned picture, drawn off the main thread. */
    suspend fun draw(): ImageBitmap = withContext(Dispatchers.Default) { turnBitmap(bitmap, quarterTurns, flipped).asImageBitmap() }
}

/** The straighten slider, turn, mirror, the crop shapes, and reset. */
@Composable
private fun CropTools(
    aspect: CropAspect,
    straighten: Float,
    onStraighten: (Float) -> Unit,
    onTurn: () -> Unit,
    onFlip: () -> Unit,
    onAspect: (CropAspect) -> Unit,
    onReset: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Straighten, stringResource(R.string.edit_straighten), tint = Color.White)
            Spacer(Modifier.width(12.dp))
            Slider(
                value = straighten,
                onValueChange = { onStraighten((it * 2).roundToInt() / 2f) },
                valueRange = -MAX_STRAIGHTEN..MAX_STRAIGHTEN,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.edit_degrees, straighten),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.width(52.dp).clickable { onStraighten(0f) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            IconButton(onClick = onTurn) { Icon(Icons.Outlined.Rotate90DegreesCw, stringResource(R.string.edit_rotate), tint = Color.White) }
            IconButton(onClick = onFlip) { Icon(Icons.Outlined.Flip, stringResource(R.string.edit_flip), tint = Color.White) }
            IconButton(onClick = onReset) { Icon(Icons.Outlined.RestartAlt, stringResource(R.string.edit_reset), tint = Color.White) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(CropAspect.entries) { entry ->
                FilterChip(
                    selected = aspect == entry,
                    onClick = { onAspect(entry) },
                    label = {
                        Text(
                            when (entry) {
                                CropAspect.Free -> stringResource(R.string.edit_aspect_free)
                                CropAspect.Original -> stringResource(R.string.edit_aspect_original)
                                CropAspect.Square -> stringResource(R.string.edit_aspect_square)
                                CropAspect.FourThree -> "4:3"
                                CropAspect.ThreeFour -> "3:4"
                                CropAspect.SixteenNine -> "16:9"
                            },
                        )
                    },
                )
            }
        }
    }
}

/**
 * One-tap Enhance ([onEnhance]), then a chip per adjustment and a slider for the chosen one,
 * from -100 to 100 (or 0 to 100 for vignette and sharpening).
 */
@Composable
private fun AdjustTools(
    selected: Adjustment,
    adjustments: Adjustments,
    onSelect: (Adjustment) -> Unit,
    onChange: (Adjustments) -> Unit,
    onEnhance: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                AssistChip(
                    onClick = onEnhance,
                    label = { Text(stringResource(R.string.edit_enhance)) },
                    leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, Modifier.size(18.dp)) },
                )
            }
            items(Adjustment.entries) { entry ->
                FilterChip(
                    selected = selected == entry,
                    onClick = { onSelect(entry) },
                    label = { Text(stringResource(entry.label)) },
                    leadingIcon = { Icon(entry.icon, contentDescription = null, Modifier.size(18.dp)) },
                )
            }
        }
        val value = selected.read(adjustments)
        Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = value,
                onValueChange = { onChange(selected.write(adjustments, it)) },
                valueRange = selected.from..1f,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                (value * 100).roundToInt().toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.width(40.dp).clickable { onChange(selected.write(adjustments, 0f)) },
            )
        }
    }
}

/** Each filter and mood as a small preview of the photo with its name, scrolled to the moods when [moodsFirst]. */
@Composable
private fun FilterTools(tiny: ImageBitmap?, current: Filter, moodsFirst: Boolean, onPick: (Filter) -> Unit) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = if (moodsFirst) Filter.Airy.ordinal else 0,
    )
    LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(Filter.entries) { entry ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onPick(entry) }) {
                val shape = RoundedCornerShape(16.dp)
                val ring = if (entry == current) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
                if (tiny != null) {
                    Image(
                        tiny,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = colorFilterOf(filterMatrix(entry)),
                        modifier = Modifier.size(72.dp).clip(shape).then(ring),
                    )
                }
                Text(
                    stringResource(filterName(entry)),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** The name shown for [filter]. */
private fun filterName(filter: Filter): Int = when (filter) {
    Filter.None -> R.string.filter_none
    Filter.Vivid -> R.string.filter_vivid
    Filter.Warm -> R.string.filter_warm
    Filter.Cool -> R.string.filter_cool
    Filter.Fade -> R.string.filter_fade
    Filter.Mono -> R.string.filter_mono
    Filter.Noir -> R.string.filter_noir
    Filter.Sepia -> R.string.filter_sepia
    Filter.Airy -> R.string.mood_airy
    Filter.Golden -> R.string.mood_golden
    Filter.NightLights -> R.string.mood_night_lights
    Filter.Film -> R.string.mood_film
    Filter.Pastel -> R.string.mood_pastel
    Filter.Crisp -> R.string.mood_crisp
    Filter.Matte -> R.string.mood_matte
    Filter.TealOrange -> R.string.mood_teal_orange
}
