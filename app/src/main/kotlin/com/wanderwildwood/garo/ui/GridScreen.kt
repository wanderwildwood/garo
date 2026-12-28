package com.wanderwildwood.garo.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.top_app_bar.TopAppBarMMD
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.cloud.CloudItem
import com.wanderwildwood.garo.media.Clock
import com.wanderwildwood.garo.media.Decoder
import com.wanderwildwood.garo.media.Folder

/**
 * One folder's pictures, a few to a row.
 *
 * Each row is one item of MMD's list rather than a cell of a lazy grid, which is what gets it
 * the list's own way of moving — a screenful to a swipe, no scrollbar at the side — instead
 * of a grid that coasts. A row's height is known before any picture decodes, because every
 * cell is square, so stepping by rows is stepping by screens.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GridScreen(
    folder: Folder,
    perRow: Int,
    decoder: Decoder,
    listState: LazyListState,
    onBack: () -> Unit,
    onOpen: (index: Int) -> Unit,
    /** A picture held; null where holding means nothing. */
    onHold: ((index: Int) -> Unit)? = null,
    /** Pictures marked — to choose for another app, or to delete together; drawn with a bold edge. */
    chosen: Set<Long> = emptySet(),
    actions: @Composable RowScope.() -> Unit = {},
    /** Said in place of the grid while it has nothing to show: an album still being read. */
    note: String? = null,
    /** A swipe down at the top of the first page; null where there is nothing to ask again. */
    onPullAtTop: (() -> Unit)? = null,
    /** What a pull set going, said above the pictures while there is something to say. */
    pulled: Pulled? = null,
    /** Which server a pull asks, for the words of that line. */
    pullFrom: PullFrom = PullFrom.IMMICH,
    /** A Nextcloud folder's own folders, listed above its pictures. */
    subfolders: List<CloudItem> = emptyList(),
    onSubfolder: (CloudItem) -> Unit = {},
    /** A short line above the pictures that stays: the private album's word on uninstalling. */
    line: String? = null,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBarMMD(
                title = { TextMMD(text = folder.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BarButton(Icons.Back, stringResource(R.string.grid_cd_back), onBack) },
                actions = actions,
            )
        },
    ) { padding ->
        val rows = folder.pictures.chunked(perRow)
        if (rows.isEmpty() && subfolders.isEmpty() && note != null) {
            Box(Modifier.fillMaxSize().padding(padding)) { Explain(text = note) }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
        PulledLine(pulled, pullFrom)
        if (line != null) {
            TextMMD(
                text = line,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Asked for at the size it is drawn, so the phone hands back a thumbnail that
            // fills the square without being stretched up from a smaller one.
            val cellPx = with(LocalDensity.current) { (maxWidth / perRow).roundToPx() }
            val rowPx = with(LocalDensity.current) {
                steadyRowHeight(
                    width = (maxWidth - GAP * 2).roundToPx(),
                    height = (maxHeight - GAP).roundToPx(),
                    perRow = perRow,
                    rows = rows.size,
                    gap = GAP.roundToPx(),
                    bar = BAR.roundToPx(),
                    othersAbove = subfolders.isNotEmpty(),
                )
            }
            val rowHeight = rowPx?.let { with(LocalDensity.current) { it.toDp() } }
            PagedColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(GAP),
                modifier = Modifier.fillMaxSize().padding(start = GAP, end = GAP, top = GAP),
                onPullAtTop = onPullAtTop,
                showCutRow = true,
            ) {
                items(subfolders, key = { "sub-" + it.path }) { sub ->
                    Column {
                        CloudRow(sub.name, onClick = { onSubfolder(sub) }, modifier = Modifier.padding(start = 16.dp))
                        DottedRule(start = 52.dp, end = 16.dp)
                    }
                }
                // The row's place as well: a picture listed twice must not give two rows one key.
                items(rows.size, key = { "$it:" + rows[it].first().id }) { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(GAP), modifier = Modifier.fillMaxWidth()) {
                        rows[r].forEachIndexed { c, picture ->
                            Box(Modifier.weight(1f).then(if (rowHeight != null) Modifier.height(rowHeight) else Modifier.aspectRatio(1f))) {
                            Thumbnail(
                                decoder = decoder,
                                picture = picture,
                                px = cellPx,
                                modifier = Modifier
                                    .matchParentSize()
                                    .combinedClickable(
                                        onClick = { onOpen(r * perRow + c) },
                                        onLongClick = onHold?.let { hold -> { hold(r * perRow + c) } },
                                    )
                                    .then(
                                        // State by the edge, not by a tick or a tint: a tick is
                                        // a smudge at this size, and a tint is lost in a photo.
                                        if (picture.id in chosen) {
                                            Modifier.border(CHOSEN_EDGE, MaterialTheme.colorScheme.onSurface)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                            // A video says so, and how long it is: black on a white label, which
                            // reads over any picture where a white triangle on the picture does not.
                            if (picture.video) {
                                TextMMD(
                                    // A server that does not say how long it is (Nextcloud) gets the word.
                                    text = if (picture.duration > 0) Clock.format(picture.duration) else stringResource(R.string.grid_video),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(4.dp)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .padding(horizontal = 4.dp),
                                )
                            }
                            }
                        }
                        // A short last row keeps its squares the size of the rest.
                        repeat(perRow - rows[r].size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        }
    }
}

/**
 * The height every row of pictures must have so that the scrollbar can make up its mind, in pixels,
 * or null where plain squares do.
 *
 * The bar takes width from the pictures, and a square that gets narrower gets shorter too. Six
 * pictures, two to a row, ran just past one page without the bar and fitted beside it: the bar
 * came, the rows fitted, the bar went, the rows ran over, without end. Where the rows fit beside
 * the bar but not without it, they are made as tall as the page allows, so they fit and no bar
 * comes. With folders listed above ([othersAbove]) the room left is not known here, so the rows
 * keep the height they have beside the bar, whether it is there or not.
 */
internal fun steadyRowHeight(
    width: Int,
    height: Int,
    perRow: Int,
    rows: Int,
    gap: Int,
    bar: Int,
    othersAbove: Boolean,
): Int? {
    if (rows <= 0 || perRow <= 0) return null
    fun side(wide: Int) = (wide - gap * (perRow - 1)) / perRow
    val alone = side(width)
    val beside = side(width - bar)
    if (beside <= 0) return null
    if (othersAbove) return beside
    val gaps = gap * (rows - 1)
    // A pixel or two a row either way: the layout rounds each square for itself.
    val slack = rows * 2
    if (alone * rows + gaps <= height - slack || beside * rows + gaps > height + slack) return null
    return minOf(alone, (height - gaps) / rows)
}

/** What the list's scrollbar takes from the rows' width: a 24 dp arrow with 8 dp on each side. */
private val BAR = 40.dp

/** White between pictures, wide enough to see where one photo ends and the next begins. */
private val GAP = 4.dp

/** Thick enough to read as a frame on any photograph, light or dark. */
private val CHOSEN_EDGE = 6.dp
