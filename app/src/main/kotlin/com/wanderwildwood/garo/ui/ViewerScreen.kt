package com.wanderwildwood.garo.ui

import android.app.Activity
import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.platform.LocalConfiguration
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.top_app_bar.TopAppBarMMD
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.cloud.CloudItem
import com.wanderwildwood.garo.cloud.Copies
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.wanderwildwood.garo.media.Decoder
import com.wanderwildwood.garo.media.Picture
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the viewer has for the picture it is on. */
private sealed interface Shown {
    data object Decoding : Shown
    data class Ready(val bitmap: Bitmap) : Shown
    data object Failed : Shown
}

/**
 * One picture, the whole panel, on white.
 *
 * It turns like a page rather than sliding like a film strip. A tap at either side goes back or
 * on, the way an e-reader does, and a swipe does the same; nothing moves in between, because on
 * this panel a slide is a dozen grey half-frames and then the picture anyway. A tap in the
 * middle shows or hides the bar.
 *
 * Two fingers zoom, and one finger then moves about the enlarged picture; while it is enlarged,
 * taps at the sides do not turn the page, since a thumb exploring a corner would otherwise lose
 * its place. Pinching back to the whole picture lets them turn pages again. There is no
 * double-tap: to tell a double tap from a single one, every single tap would have to wait,
 * and a page turn that waits is the thing an e-ink reader learns to hate.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    pictures: List<Picture>,
    startIndex: Int,
    decoder: Decoder,
    /** False for a picture another app handed over: it is not ours to delete. */
    canDelete: Boolean,
    onIndex: (Int) -> Unit,
    onBack: () -> Unit,
    onDelete: (Picture) -> Unit,
    /** The title tapped: "3 of 80" leads to the folder those 80 are in. */
    onTitle: (() -> Unit)? = null,
    /** A copy of a Nextcloud picture saved to the phone. */
    onSaved: () -> Unit = {},
    /** An edited copy saved where the reader chose, with when the editor was opened: the app turns to it. */
    onEdited: (Uri, Long) -> Unit = { _, _ -> },
    /** Opened on an edited copy just saved: the foot says so until the next press. */
    justSaved: Boolean = false,
    /** The index's id of an edited copy saved into this folder: shown once the folder has it. */
    turnTo: Long? = null,
    /** Moving a picture on the phone into the private album; null where it is not offered. */
    onMoveToPrivate: ((Picture) -> Unit)? = null,
    /** Before the first move: the move asks once, saying that uninstalling deletes private pictures. */
    warnBeforeMove: Boolean = false,
    /** Set inside the private album: its own few actions take the place of the usual ones. */
    sealed: SealedActions? = null,
    /** Something to say at the foot from outside the viewer, said once and then [onNoteSaid]. */
    note: Int? = null,
    onNoteSaid: () -> Unit = {},
) {
    if (pictures.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var chosen by rememberSaveable { mutableStateOf(startIndex) }
    // The picture on show, by its id as well as its place: a picture saved from the editor joins
    // the folder above this one, and the place alone would then hold a different photo.
    var chosenId by rememberSaveable { mutableStateOf(pictures.getOrNull(startIndex)?.id) }
    // A picture just saved from the editor, to be shown as soon as the folder has it.
    var savedId by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(turnTo) { if (turnTo != null) savedId = turnTo }
    val ids = remember(pictures) { pictures.map { it.id } }
    val index = Viewing.index(ids, savedId, chosenId, chosen)
    val picture = pictures[index]
    LaunchedEffect(index, picture.id) {
        chosen = index
        chosenId = picture.id
        if (picture.id == savedId) savedId = null
        onIndex(index)
    }
    // What a save or a share did, in words at the foot, until the next press: on this panel a
    // message on a timer could be gone before it had been read.
    var notice by remember { mutableStateOf<Int?>(if (justSaved) R.string.edit_saved else null) }
    LaunchedEffect(notice) {
        if (notice != null) {
            NextPress.await()
            notice = null
        }
    }
    LaunchedEffect(note) {
        if (note != null) {
            notice = note
            onNoteSaid()
        }
    }
    // The two questions asked by a second tap: moving to private the first time, and deleting a
    // private picture for good. What they ask is said at the foot; turning the page lets it go.
    val armedSlot = rememberArmedKey<Int>(picture.uri)
    val armedAction = armedSlot.value
    var editOpened by rememberSaveable { mutableStateOf(0L) }
    val edit = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val saved = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && saved != null) {
            notice = R.string.edit_saved
            onEdited(saved, editOpened)
        }
    }

    var barShown by rememberSaveable { mutableStateOf(true) }
    var infoOpen by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val longSide = remember(context) {
        val m = context.resources.displayMetrics
        2 * max(m.widthPixels, m.heightPixels)
    }

    // Keyed on the picture, so turning the page starts from a fresh state rather than the
    // previous picture's — which would otherwise be drawn for a frame under the new number,
    // and on this panel a frame is a full repaint.
    var shown by remember(picture.uri) {
        mutableStateOf(decoder.cachedFull(picture)?.let { Shown.Ready(it) } ?: Shown.Decoding)
    }
    LaunchedEffect(picture.uri) {
        if (shown !is Shown.Ready) shown = decoder.full(picture, longSide)?.let { Shown.Ready(it) } ?: Shown.Failed
    }

    // The pictures either side, decoded while this one is being looked at.
    LaunchedEffect(picture.uri, shown is Shown.Ready) {
        if (shown !is Shown.Ready) return@LaunchedEffect
        pictures.getOrNull(index + 1)?.let { decoder.full(it, longSide) }
        pictures.getOrNull(index - 1)?.let { decoder.full(it, longSide) }
    }

    fun turn(by: Int) {
        val next = index + by
        if (next in pictures.indices) {
            chosen = next
            chosenId = pictures[next].id
            savedId = null
        }
    }

    var choosing by rememberSaveable { mutableStateOf(false) }
    var tapping by rememberSaveable(picture.uri) { mutableStateOf(false) }
    val canTap = remember(context) {
        android.nfc.NfcAdapter.getDefaultAdapter(context) != null &&
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
    }
    var sharing by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var sharingType by rememberSaveable { mutableStateOf<String?>(null) }
    fun shareWithApp(uri: Uri = picture.uri, type: String? = null) {
        sharingType = type ?: context.contentResolver.getType(uri)
        sharing = listOf(uri.toString())
    }
    sharing?.let { list ->
        ShareListScreen(list.map(Uri::parse), list.map { sharingType }, onClose = { sharing = null })
        return
    }
    if (tapping) {
        ShareByTapScreen(picture, onClose = { tapping = false })
        return
    }

    // A picture in Nextcloud is fetched whole before it is shared or saved; the line at the foot
    // says so meanwhile, and only one fetch runs at a time.
    val scope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf<Job?>(null) }
    fun withOriginal(item: CloudItem, then: suspend (File) -> Unit) {
        if (fetching?.isActive == true) return
        fetching = scope.launch {
            val file = try {
                decoder.cloudOriginal(item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = R.string.cloud_fetch_failed
                null
            }
            if (file != null) then(file)
            fetching = null
        }
    }
    fun shareFromCloud(item: CloudItem) = withOriginal(item) { file ->
        val copy = runCatching { withContext(Dispatchers.IO) { Copies.forSharing(context, file, item) } }.getOrNull()
        if (copy == null) {
            notice = R.string.cloud_fetch_failed
        } else {
            shareWithApp(FileProvider.getUriForFile(context, context.packageName + ".files", copy), Copies.type(item))
        }
    }
    // Save asks where to put the copy, through Android's own "save as" screen.
    var waiting by remember { mutableStateOf<Pair<File, CloudItem>?>(null) }
    val chooseWhere = rememberLauncherForActivityResult(SaveAs()) { destination ->
        val held = waiting
        waiting = null
        if (destination != null && held != null) {
            scope.launch {
                val saved = runCatching {
                    withContext(Dispatchers.IO) { Copies.saveTo(context, held.first, destination) }
                }.isSuccess
                notice = if (saved) R.string.cloud_saved else R.string.cloud_save_failed
                if (saved) onSaved()
            }
        }
    }
    fun saveFromCloud(item: CloudItem) = withOriginal(item) { file ->
        waiting = file to item
        val ask = SaveAs.Ask(Copies.suggestedName(item), Copies.type(item))
        if (runCatching { chooseWhere.launch(ask) }.isFailure) {
            waiting = null
            notice = R.string.cloud_save_failed
        }
    }

    // A video plays on its own screen; until then its first frame stands in the viewer like a
    // picture, with a play button over it, and pages turn past it as past any other.
    var playing by rememberSaveable(picture.uri) { mutableStateOf(false) }
    if (playing) {
        // A video in Nextcloud streams from there, the sign-in going in a header, not the address.
        val item = picture.cloud
        val files = decoder.cloud
        if (item != null && files != null) {
            VideoPlayer(Uri.parse(files.fileUrl(item.path)), headers = files.headers(), onClose = { playing = false })
        } else {
            VideoPlayer(picture.uri, onClose = { playing = false })
        }
        return
    }

    // What can be done with the picture on show: the bar's icons upright, a column of words
    // beside the picture when the phone is turned.
    val actions = if (sealed != null) buildList {
        // In the private album: no Share and no Edit, which would hand the picture to other apps
        // or write a copy outside the album.
        add(ViewerAction(Icons.Info, R.string.viewer_cd_info, R.string.viewer_cd_info) { infoOpen = true })
        add(ViewerAction(Icons.Unlocked, R.string.private_move_back, R.string.private_move_back) { sealed.onMoveBack(picture) })
        add(ViewerAction(Icons.Delete, R.string.viewer_cd_delete, R.string.viewer_cd_delete) {
            armedSlot.press(R.string.private_delete_armed) { sealed.onDelete(picture) }
        })
    } else buildList {
        add(ViewerAction(Icons.Info, R.string.viewer_cd_info, R.string.viewer_cd_info) { infoOpen = true })
        // Pictures only, and only those on the phone: the edited copy is saved where the reader chooses.
        if (!picture.onServer && !picture.video) add(ViewerAction(Icons.Edit, R.string.viewer_cd_edit, R.string.viewer_cd_edit) {
            // For a result: the saved picture comes back, and the app turns to it.
            editOpened = System.currentTimeMillis()
            edit.launch(
                Intent(context, com.wanderwildwood.garo.EditActivity::class.java)
                    .setData(picture.uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        })
        val inCloud = picture.cloud
        if (inCloud != null) {
            // Read-only: share a copy, or keep one on the phone; nothing changes in Nextcloud.
            add(ViewerAction(Icons.Share, R.string.viewer_cd_share, R.string.viewer_cd_share) { shareFromCloud(inCloud) })
            add(ViewerAction(Icons.Download, R.string.viewer_cd_save, R.string.viewer_save) { saveFromCloud(inCloud) })
        } else if (picture.remote == null) {
            // An Immich picture is not a file here to hand over. A phone that can tap offers both
            // ways; any other goes straight to the apps.
            add(ViewerAction(Icons.Share, R.string.viewer_cd_share, R.string.viewer_cd_share) {
                if (canTap && !picture.video) choosing = true else shareWithApp()
            })
        }
        // Pictures on the phone only: not a video, not one on a server, not one another app handed over.
        if (onMoveToPrivate != null && !picture.onServer && !picture.video && picture.handed == null) {
            add(ViewerAction(Icons.Lock, R.string.private_move, R.string.private_move) {
                if (warnBeforeMove) armedSlot.press(R.string.private_move_armed) { onMoveToPrivate(picture) } else onMoveToPrivate(picture)
            })
        }
        if (canDelete && !picture.onServer) {
            add(ViewerAction(Icons.Delete, R.string.viewer_cd_delete, R.string.viewer_cd_delete) { onDelete(picture) })
        }
    }
    val position = if (pictures.size > 1) stringResource(R.string.viewer_position, index + 1, pictures.size) else picture.name

    // The picture and anything drawn over it, whichever way the phone is held.
    val pane: @Composable BoxScope.(wide: Boolean) -> Unit = { wide ->
        when (val s = shown) {
            Shown.Decoding -> Unit
            // A video another app handed over may have no still to show; its play button is enough.
            Shown.Failed -> if (!picture.video) {
                val why = decoder.failure(picture)
                Explain(
                    text = stringResource(
                        when {
                            why is SecurityException || why?.cause is SecurityException -> R.string.viewer_failed_denied
                            why is java.io.FileNotFoundException -> R.string.viewer_failed_gone
                            else -> R.string.viewer_failed
                        },
                    ),
                )
            }
            is Shown.Ready -> Zoomable(
                bitmap = s.bitmap,
                key = picture.uri,
                original = decoder.originalSize(picture)?.let { IntSize(it.width, it.height) },
                detail = if (picture.video || picture.remote != null) null else { area, sc -> decoder.region(picture, area, sc) },
                doubleTap = !picture.video,
                onTap = { fraction, zoomed ->
                    when {
                        zoomed -> barShown = !barShown
                        fraction < 1f / 3 -> turn(-1)
                        fraction > 2f / 3 -> turn(+1)
                        else -> barShown = !barShown
                    }
                },
                onSwipe = { turn(it) },
            )
        }

        if (picture.video && shown !is Shown.Decoding) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { playing = true },
            ) {
                Icon(Icons.Play, stringResource(R.string.video_cd_play), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(36.dp))
            }
        }

        // Turned: where in the folder this is, at the foot of the picture, where the bar's title
        // would be upright.
        if (wide && barShown) {
            TextMMD(
                text = if (picture.cloud != null) stringResource(R.string.viewer_from, position, stringResource(R.string.folders_nextcloud)) else position,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(MaterialTheme.colorScheme.surface)
                    .then(if (onTitle != null) Modifier.clickable(onClick = onTitle) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }

    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        // The picture takes the panel; the buttons stand in a column at the right, in words.
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { pane(true) }
            if (barShown) {
                VerticalDivider(color = MaterialTheme.colorScheme.onSurface)
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    modifier = Modifier
                        .width(136.dp)
                        .fillMaxHeight()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    actions.forEach { a ->
                        ColumnButton(stringResource(a.label), a.onClick)
                    }
                    ColumnButton(stringResource(R.string.viewer_cd_back), onBack)
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            pane(false)
            if (barShown) {
                TopAppBarMMD(
                    title = {
                        TextMMD(
                            text = position,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onTitle != null) Modifier.clickable(onClick = onTitle) else Modifier,
                        )
                    },
                    navigationIcon = { BarButton(Icons.Back, stringResource(R.string.viewer_cd_back), onBack) },
                    actions = {
                        actions.forEach { a -> BarButton(a.icon, stringResource(a.description), a.onClick) }
                    },
                )
            }
        }
    }

    val foot = armedAction ?: if (fetching != null) R.string.cloud_fetching else notice
    if (foot != null) {
        Box(Modifier.fillMaxSize()) {
            TextMMD(
                text = stringResource(foot),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }

    if (infoOpen) InfoDialog(picture = picture, onDismiss = { infoOpen = false })
    if (choosing) ShareChoiceDialog(
        onApp = { choosing = false; shareWithApp() },
        onTap = { choosing = false; tapping = true },
        onDismiss = { choosing = false },
    )
}

/**
 * A picture fitted to the panel, with pinch-to-zoom and a one-finger pan once enlarged.
 *
 * Written out by hand rather than with `detectTransformGestures`, which takes every one-finger
 * drag as a pan and leaves nothing for the swipe that turns the page. Here one finger is a pan
 * only while the picture is enlarged; otherwise it is a tap or a swipe, decided when it lifts.
 * The pan follows the finger and stops when the finger does — no fling, nothing coasting.
 *
 * A double tap jumps to one picture pixel per screen pixel, or back to fitted. The bitmap is only
 * screen-sized, so past that the part of the original in view is decoded at full detail
 * ([detail]) and drawn over it, a moment after the finger settles.
 */
@Composable
private fun Zoomable(
    bitmap: Bitmap,
    key: Any,
    /** The original's size in pixels, when it is more than [bitmap] holds; null when [bitmap] is all there is. */
    original: IntSize?,
    /** The part of the original at [Rect] (its pixels) at the given scale, or null. */
    detail: (suspend (Rect, Float) -> Bitmap?)?,
    /** False for a video's still, where a tap is only a tap. */
    doubleTap: Boolean,
    /** Where across the panel the tap landed, 0 to 1, and whether the picture is enlarged. */
    onTap: (fraction: Float, zoomed: Boolean) -> Unit,
    /** +1 for on, -1 for back. */
    onSwipe: (Int) -> Unit,
) {
    var scale by remember(key) { mutableFloatStateOf(1f) }
    var offset by remember(key) { mutableStateOf(Offset.Zero) }
    var sharp by remember(key) { mutableStateOf<Sharp?>(null) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val slop = LocalViewConfiguration.current.touchSlop
    val doubleTapMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val swipe = with(LocalDensity.current) { 48.dp.toPx() }
    val near = with(LocalDensity.current) { 96.dp.toPx() }
    val fullW = original?.width ?: bitmap.width
    val fullH = original?.height ?: bitmap.height

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        // The size the picture is drawn at before any zoom: fitted inside the panel.
        val fit = min(boxW / bitmap.width, boxH / bitmap.height)
        val fitW = bitmap.width * fit
        val fitH = bitmap.height * fit
        // Screen pixels per original pixel when fitted.
        val fitFull = min(boxW / fullW, boxH / fullH)
        val maxZoom = max(MAX_ZOOM, oneToOneScale(boxW, boxH, fullW, fullH))

        fun clamp(o: Offset, s: Float): Offset = clampOffset(o, s, fitW, fitH, boxW, boxH)

        // Full detail for what is in view, once the picture has been enlarged past what the
        // screen-sized bitmap holds. Waits for the picture to hold still, and takes a window
        // half a screen bigger on every side so a small pan stays covered.
        LaunchedEffect(key, boxW, boxH, fullW, fullH) {
            if (detail == null) return@LaunchedEffect
            snapshotFlow { ZoomState(scale, offset) }.collectLatest { z ->
                val perPixel = z.scale * fitFull
                if (z.scale <= 1.02f || perPixel <= bitmap.width.toFloat() / fullW) {
                    sharp = null
                    return@collectLatest
                }
                val visW = boxW / perPixel
                val visH = boxH / perPixel
                val left = fullW / 2f + (-boxW / 2 - z.offset.x) / perPixel
                val top = fullH / 2f + (-boxH / 2 - z.offset.y) / perPixel
                val want = min(1f, perPixel)
                val have = sharp
                if (have != null && have.scale >= want * 0.99f &&
                    have.area.left <= left && have.area.top <= top &&
                    have.area.right >= left + visW && have.area.bottom >= top + visH
                ) return@collectLatest
                delay(150)
                val area = Rect(
                    (left - visW / 2).toInt().coerceAtLeast(0),
                    (top - visH / 2).toInt().coerceAtLeast(0),
                    (left + visW * 1.5f).toInt().coerceAtMost(fullW),
                    (top + visH * 1.5f).toInt().coerceAtMost(fullH),
                )
                if (area.width() < 1 || area.height() < 1) return@collectLatest
                detail(area, want)?.let { sharp = Sharp(it.asImageBitmap(), area, want) }
            }
        }

        // The touches are read on this unscaled box, not on the picture: a layer that has been
        // scaled reports positions in its own scaled space, and every pan would run at the
        // wrong speed.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(key, boxW, boxH, fullW, fullH, doubleTap) {
                    val centre = Offset(boxW / 2, boxH / 2)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var travelled = Offset.Zero
                        var pinched = false
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2) {
                                pinched = true
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val focus = event.calculateCentroid(useCurrent = true) - centre
                                val newScale = (scale * zoom).coerceIn(1f, maxZoom)
                                // Keep the point between the fingers where it is while the scale changes.
                                val moved = (offset - focus) * (newScale / scale) + focus + pan
                                scale = newScale
                                offset = clamp(moved, newScale)
                                event.changes.forEach { it.consume() }
                            } else if (!pinched && fingers == 1) {
                                val change = event.changes.first { it.pressed }
                                val delta = change.positionChange()
                                travelled += delta
                                if (scale > 1f) {
                                    offset = clamp(offset + delta, scale)
                                    change.consume()
                                }
                            }
                            pressed = event.changes.any { it.pressed }
                        }

                        if (scale < 1.02f) {
                            scale = 1f
                            offset = Offset.Zero
                        }
                        if (pinched) return@awaitEachGesture

                        val still = travelled.getDistance() < slop
                        if (still && doubleTap) {
                            // Whether this was one tap or the first of two is known only when
                            // the time for a second has gone by; the single-tap action waits for it.
                            val second = withTimeoutOrNull(doubleTapMs) {
                                awaitFirstDown(requireUnconsumed = false)
                            }
                            if (second == null || (second.position - down.position).getDistance() > near) {
                                onTap(down.position.x / boxW, scale > 1f)
                                // A far-off second touch is a gesture of its own; its pointer
                                // is simply let go of here.
                                return@awaitEachGesture
                            }
                            var travelled2 = Offset.Zero
                            var fingersSeen = 1
                            var pressed2 = true
                            while (pressed2) {
                                val event = awaitPointerEvent()
                                fingersSeen = max(fingersSeen, event.changes.count { it.pressed })
                                val change = event.changes.firstOrNull { it.pressed }
                                if (change != null && fingersSeen == 1) {
                                    val delta = change.positionChange()
                                    travelled2 += delta
                                    if (scale > 1f) {
                                        offset = clamp(offset + delta, scale)
                                        change.consume()
                                    }
                                }
                                pressed2 = event.changes.any { it.pressed }
                            }
                            if (fingersSeen == 1 && travelled2.getDistance() < slop) {
                                val z = doubleTapZoom(
                                    ZoomState(scale, offset),
                                    second.position - centre,
                                    boxW, boxH, fullW, fullH,
                                )
                                scale = z.scale
                                offset = z.offset
                            } else {
                                onTap(down.position.x / boxW, scale > 1f)
                                if (scale <= 1f && abs(travelled2.x) > swipe && abs(travelled2.x) > abs(travelled2.y)) {
                                    onSwipe(if (travelled2.x < 0) +1 else -1)
                                }
                            }
                            return@awaitEachGesture
                        }
                        when {
                            still -> onTap(down.position.x / boxW, scale > 1f)
                            scale > 1f -> Unit
                            abs(travelled.x) > swipe && abs(travelled.x) > abs(travelled.y) ->
                                onSwipe(if (travelled.x < 0) +1 else -1)
                        }
                    }
                },
        ) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    .keepColors(),
            )
            // The sharp window, placed on the panel by the same arithmetic, in whole pixels so
            // that at 1:1 each picture pixel lands on one screen pixel.
            val s = sharp
            if (s != null && scale > 1f) {
                Canvas(Modifier.fillMaxSize().keepColors()) {
                    val per = scale * fitFull
                    val x = boxW / 2 + offset.x + (s.area.left - fullW / 2f) * per
                    val y = boxH / 2 + offset.y + (s.area.top - fullH / 2f) * per
                    val x2 = boxW / 2 + offset.x + (s.area.right - fullW / 2f) * per
                    val y2 = boxH / 2 + offset.y + (s.area.bottom - fullH / 2f) * per
                    drawImage(
                        s.image,
                        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = IntSize((x2.roundToInt() - x.roundToInt()).coerceAtLeast(1), (y2.roundToInt() - y.roundToInt()).coerceAtLeast(1)),
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        }
    }
}

/** One thing to do with the picture: its icon in the bar, its word in the turned column. */
private class ViewerAction(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    @androidx.annotation.StringRes val description: Int,
    @androidx.annotation.StringRes val label: Int,
    val onClick: () -> Unit,
)

/** A button in the turned viewer's column: a word in an outlined box, 48 dp high at least. */
@Composable
private fun ColumnButton(text: String, onClick: () -> Unit) {
    OutlinedButtonMMD(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        TextMMD(text = text, maxLines = 1, softWrap = false, modifier = Modifier.narrowToFit())
    }
}

/** A window of the original at full detail: [area] in its pixels, decoded at [scale] of them. */
private class Sharp(val image: ImageBitmap, val area: Rect, val scale: Float)

/** Pinching goes to four times fitted at least; a double tap may go further, to 1:1. */
private const val MAX_ZOOM = 4f

/** Which picture the viewer is on, worked out again whenever the folder's pictures change. */
internal object Viewing {
    /**
     * The place in [ids] of the picture to show: one just saved from the editor once the folder
     * has it, else the one already on show wherever it now is, else — when that one has gone, as
     * after a delete — the same place, which now holds the next picture.
     */
    fun index(ids: List<Long>, saved: Long?, current: Long?, place: Int): Int {
        if (ids.isEmpty()) return 0
        saved?.let { s -> ids.indexOf(s).takeIf { it >= 0 }?.let { return it } }
        current?.let { c -> ids.indexOf(c).takeIf { it >= 0 }?.let { return it } }
        return place.coerceIn(0, ids.lastIndex)
    }
}
