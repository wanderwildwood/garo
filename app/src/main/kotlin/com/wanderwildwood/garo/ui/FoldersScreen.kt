package com.wanderwildwood.garo.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.top_app_bar.TopAppBarMMD
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.media.Arrange
import com.wanderwildwood.garo.media.Decoder
import com.wanderwildwood.garo.media.Folder

/**
 * The first screen: every folder that holds a picture, newest first, each with its newest
 * picture beside it.
 *
 * A row rather than Fossify's grid of covers. A cover the width of a third of this panel is
 * too small to tell one beach from another, and the folder's name is what is actually read;
 * the picture beside it only confirms it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(
    state: GalleryState,
    decoder: Decoder,
    listState: LazyListState,
    onOpen: (Folder) -> Unit,
    onSettings: () -> Unit,
    onAllow: () -> Unit,
    onAppSettings: () -> Unit,
    /** Set while choosing for another app: what the bar asks, and the way out without choosing. */
    choosing: String? = null,
    onCancel: () -> Unit = {},
    /** What an empty list says, when it is not simply that the phone has no pictures. */
    none: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** Hiding a folder by hand; null where hiding is not offered, as while choosing. */
    onHide: ((Folder) -> Unit)? = null,
    /** A swipe down at the top of the first page; null where there is nothing to ask again. */
    onPullAtTop: (() -> Unit)? = null,
    /** What a pull set going, said above the list while there is something to say. */
    pulled: Pulled? = null,
    /** Which server a pull asks, for the words of that line. */
    pullFrom: PullFrom = PullFrom.IMMICH,
    /** A Nextcloud folder opened, by its path ("" for the top). */
    onOpenCloud: (String) -> Unit = {},
    /** The private album's row, under the phone's folders; null where it is not offered. */
    onOpenPrivate: (() -> Unit)? = null,
    /** Whether the private album holds anything, so a phone with no other pictures still lists it. */
    privateHeld: Boolean = false,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            if (choosing == null) {
                TopAppBarMMD(
                    title = { TextMMD(text = stringResource(R.string.app_name)) },
                    actions = { BarButton(Icons.Settings, stringResource(R.string.folders_cd_settings), onSettings) },
                )
            } else {
                TopAppBarMMD(
                    title = { TextMMD(text = choosing, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { BarButton(Icons.Close, stringResource(R.string.pick_cd_cancel), onCancel) },
                    actions = actions,
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.reading -> Unit
                state.access == Access.ASK -> Explain(
                    text = stringResource(R.string.folders_need_permission),
                    button = stringResource(R.string.folders_allow),
                    onClick = onAllow,
                )
                state.access == Access.REFUSED -> Explain(
                    text = stringResource(R.string.folders_refused),
                    button = stringResource(R.string.folders_open_app_settings),
                    onClick = onAppSettings,
                )
                state.folders.isEmpty() && state.server == Server.NONE && !state.cloud.on && !(privateHeld && onOpenPrivate != null) ->
                    Explain(text = none ?: stringResource(R.string.folders_none))
                else -> Column(Modifier.fillMaxSize()) {
                    PulledLine(pulled, pullFrom)
                    FolderList(state, decoder, listState, onOpen, onHide, onPullAtTop, onOpenCloud, onOpenPrivate)
                }
            }
        }
    }
}

/**
 * The phone's folders, and below them, when a server is set, its albums under their own heading.
 * With no server there are no headings at all: a heading over the only list there is would be
 * a label on the obvious.
 */
@Composable
private fun FolderList(
    state: GalleryState,
    decoder: Decoder,
    listState: LazyListState,
    onOpen: (Folder) -> Unit,
    onHide: ((Folder) -> Unit)?,
    onPullAtTop: (() -> Unit)?,
    onOpenCloud: (String) -> Unit,
    onOpenPrivate: (() -> Unit)?,
) {
    val coverPx = with(LocalDensity.current) { COVER.roundToPx() }
    val withImmich = state.server != Server.NONE
    val cloud = state.cloud
    val withServer = withImmich || cloud.on
    // The list holds on to the row at its top by key, so "All pictures" coming back above it —
    // shown again from settings, or a second folder appearing — would land just out of sight.
    // A list that was at its top stays at its top.
    val first = state.folders.firstOrNull()?.key
    LaunchedEffect(first) {
        if (!withServer && first == Arrange.ALL && listState.firstVisibleItemIndex == 1 && listState.firstVisibleItemScrollOffset == 0) {
            listState.scrollToItem(0)
        }
    }
    PagedColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(start = 20.dp),
        onPullAtTop = onPullAtTop,
        showCutRow = true,
    ) {
        if (withServer) item(key = "h-phone") { Heading(stringResource(R.string.folders_on_phone)) }
        if (withServer && state.folders.isEmpty()) {
            item(key = "none-phone") { Note(stringResource(R.string.folders_none)) }
        }
        itemsIndexed(state.folders, key = { _, it -> it.key }) { i, it ->
            Column {
                FolderRow(it, decoder, coverPx, onOpen, onHide)
                if (i < state.folders.lastIndex) DottedRule(start = COVER + 16.dp, end = 20.dp)
            }
        }
        // Last of the phone's: it is on the phone, but none of its pictures are in the index.
        if (onOpenPrivate != null) {
            item(key = "private") {
                Column {
                    if (state.folders.isNotEmpty()) DottedRule(start = COVER + 16.dp, end = 20.dp)
                    PrivateRow(onOpenPrivate)
                }
            }
        }

        if (withImmich) {
            item(key = "h-immich") { Heading(stringResource(R.string.folders_immich)) }
            // Said, not hidden: the albums below may be what was last seen rather than what is
            // there now, and the reader should know which.
            val note = when (state.server) {
                Server.ASKING -> if (state.albums.isEmpty()) R.string.immich_asking else null
                Server.UNREACHABLE -> if (state.albums.isEmpty()) R.string.immich_unreachable else R.string.immich_unreachable_last_seen
                Server.REFUSED -> R.string.immich_refused
                else -> if (state.albums.isEmpty()) R.string.immich_no_albums else null
            }
            if (note != null) item(key = "immich-note") { Note(stringResource(note)) }
            itemsIndexed(state.albums, key = { _, it -> it.key }) { i, it ->
                Column {
                    FolderRow(it, decoder, coverPx, onOpen)
                    if (i < state.albums.lastIndex) DottedRule(start = COVER + 16.dp, end = 20.dp)
                }
            }
        }

        if (cloud.on) {
            item(key = "h-nextcloud") { Heading(stringResource(R.string.folders_nextcloud)) }
            // The folders under the backup folder, as last read; then the way to everything else.
            val note = when (cloud.topAnswer) {
                Server.ASKING -> if (cloud.top.isEmpty()) R.string.cloud_asking else null
                Server.UNREACHABLE -> R.string.cloud_unreachable
                Server.REFUSED -> R.string.cloud_refused
                else -> null
            }
            if (note != null) item(key = "nextcloud-note") { Note(stringResource(note)) }
            items(cloud.top, key = { "nextcloud-" + it.path }) {
                Column {
                    CloudRow(it.name, onClick = { onOpenCloud(it.path) })
                    DottedRule(start = 36.dp, end = 20.dp)
                }
            }
            item(key = "nextcloud-all") { CloudRow(stringResource(R.string.cloud_all_files), onClick = { onOpenCloud("") }) }
        }
    }
}

/**
 * A folder: its newest picture, its name, how many. Held, it offers to hide itself, the way a
 * row in this shop asks — it says what a second tap will do, and stays armed, with no timer,
 * until the next other touch, Back or leaving, so a stray hold leaves nothing live.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(folder: Folder, decoder: Decoder, coverPx: Int, onOpen: (Folder) -> Unit, onHide: ((Folder) -> Unit)? = null) {
    var armed by rememberArmedFlag(folder.key)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (armed) {
                        armed = false
                        onHide?.invoke(folder)
                    } else {
                        onOpen(folder)
                    }
                },
                onLongClick = if (onHide != null && !folder.remote) ({ armed = true }) else null,
            )
            .padding(vertical = 10.dp),
    ) {
        Box(Modifier.size(COVER).border(1.dp, MaterialTheme.colorScheme.onSurface)) {
            folder.cover?.let {
                Thumbnail(decoder = decoder, picture = it, px = coverPx, modifier = Modifier.matchParentSize())
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            TextMMD(
                text = folder.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val videos = folder.pictures.count { it.video }
            val stills = folder.count - videos
            TextMMD(
                text = when {
                    armed -> stringResource(R.string.folders_hide_armed)
                    videos == 0 -> pluralStringResource(R.plurals.folders_count, folder.count, folder.count)
                    stills == 0 -> pluralStringResource(R.plurals.folders_videos, videos, videos)
                    else -> stringResource(
                        R.string.folders_both,
                        pluralStringResource(R.plurals.folders_count, stills, stills),
                        pluralStringResource(R.plurals.folders_videos, videos, videos),
                    )
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (armed) FontWeight.Bold else null,
            )
        }
    }
}

/** The private album: a lock where a folder's cover would be, and no count until it is opened. */
@Composable
private fun PrivateRow(onOpen: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 10.dp),
    ) {
        Box(Modifier.size(COVER).border(1.dp, MaterialTheme.colorScheme.onSurface), contentAlignment = Alignment.Center) {
            Icon(Icons.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            TextMMD(text = stringResource(R.string.private_title), style = MaterialTheme.typography.bodyLarge)
            TextMMD(text = stringResource(R.string.private_locked), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A group's name, bold over a rule — the same as Files' start page. */
@Composable
private fun Heading(text: String) {
    Column(Modifier.fillMaxWidth()) {
        TextMMD(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
        )
        HorizontalDividerMMD()
    }
}

@Composable
private fun Note(text: String) {
    TextMMD(text = text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(vertical = 12.dp))
}

/** A sentence in the middle of an empty screen, and the one thing to do about it. */
@Composable
internal fun Explain(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp),
    ) {
        TextMMD(text = text, style = MaterialTheme.typography.bodyMedium)
        if (button != null) {
            Spacer(Modifier.height(20.dp))
            OutlinedButtonMMD(onClick = onClick, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                TextMMD(text = button, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val COVER = 72.dp
