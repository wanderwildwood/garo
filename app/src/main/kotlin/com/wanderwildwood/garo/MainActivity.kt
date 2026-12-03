package com.wanderwildwood.garo

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalCursorBlinkEnabled
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mudita.mmd.ThemeMMD
import com.mudita.mmd.components.text.TextMMD
import com.wanderwildwood.garo.backup.HomeAccount
import com.wanderwildwood.garo.cloud.Cloud
import com.wanderwildwood.garo.media.Arrange
import com.wanderwildwood.garo.media.MediaIndex
import com.wanderwildwood.garo.media.Picture
import com.wanderwildwood.garo.media.SavedCopy
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import com.wanderwildwood.garo.media.Settings
import com.wanderwildwood.garo.ui.Access
import com.wanderwildwood.garo.ui.FoldersScreen
import com.wanderwildwood.garo.ui.GalleryViewModel
import com.wanderwildwood.garo.ui.GridScreen
import com.wanderwildwood.garo.ui.PullFrom
import com.wanderwildwood.garo.ui.RefreshOnResume
import com.wanderwildwood.garo.ui.houseTypography
import com.wanderwildwood.garo.ui.rememberPull
import com.wanderwildwood.garo.ui.Server
import com.wanderwildwood.garo.ui.ReceiveByTapScreen
import com.wanderwildwood.garo.ui.SettingsScreen
import com.wanderwildwood.garo.ui.ViewerScreen
import com.wanderwildwood.garo.ui.PrivateAlbumScreen
import com.wanderwildwood.garo.ui.rememberMoveToPrivate
import com.wanderwildwood.garo.ui.monochrome
import com.wanderwildwood.garo.ui.openAppSettings
import com.wanderwildwood.garo.ui.rememberAsk
import com.wanderwildwood.garo.ui.ArmedScope
import com.wanderwildwood.garo.ui.DarkSelection

class MainActivity : ComponentActivity() {
    // A notice stays until the next press; see NextPress.
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        com.wanderwildwood.garo.ui.NextPress.seen(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        com.wanderwildwood.garo.ui.NextPress.seen(event)
        return super.dispatchKeyEvent(event)
    }

    private val turner = TurnWithPhone(this)

    /**
     * Keeps the screen as it is while Android's own prompt is over it: a turn builds the window
     * again, and the prompt's answer then comes back to a screen that no longer waits for it.
     */
    fun holdTurning(held: Boolean) = turner.set(Settings(this).read().turnWithPhone, held)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        turner.set(Settings(this).read().turnWithPhone)

        // Another app asking for one picture to be shown: a file from Files, an attachment from
        // Email, the camera's "last photo". Leaving the picture leaves the app, back to whoever
        // asked.
        val handed: Uri? = intent?.takeIf { it.action in SHOW }?.data?.takeUnless { isOwnPrivateFile(this, it) }
        // How to recognise the handed picture among the index's, when it can be recognised.
        val lookFor: ((Picture) -> Boolean)? = handed?.let { uri ->
            MediaIndex.indexId(uri)?.let { id -> { p: Picture -> p.id == id } }
                ?: MediaIndex.tanaPath(uri)?.let { path -> { p: Picture -> "${p.folderPath}/${p.name}" == path } }
        }

        // The camera's gallery button, set to "All pictures": every picture in one pile, newest first.
        val everything = handed == null && intent?.action == ALL_PICTURES

        setContent {
            // The switch in Settings takes effect at once.
            val choices by viewModel<GalleryViewModel>().state.collectAsStateWithLifecycle()
            LaunchedEffect(choices.choices.turnWithPhone) { turner.set(choices.choices.turnWithPhone) }
            // A blinking cursor is a repaint twice a second on an e-ink panel, for nothing.
            CompositionLocalProvider(LocalCursorBlinkEnabled provides false) {
                ThemeMMD(colorScheme = monochrome, typography = houseTypography) { DarkSelection {
                    ArmedScope {
                        when {
                            everything -> Gallery(everything = true, onLeave = ::finish)
                            handed == null -> Gallery()
                            // One the phone's index knows — the camera's, or a file from Files — is opened
                            // in its own folder, so the pictures either side are a page-turn away.
                            lookFor != null -> Gallery(lookFor = lookFor, handed = handed, onLeave = ::finish)
                            // Anyone else's — an attachment, a file in a message — can only be shown alone.
                            else -> Outside(handed, onBack = ::finish)
                        }
                    }
                } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        turner.resume()
    }

    /** Stops listening to Home; set while the app is in front. */
    private var stopHearingHome: (() -> Unit)? = null

    // Home's Nextcloud account, when it is in use, is asked for again on each change Home
    // announces (signed in, a new password, signed out); the screen's resume asks it too.
    override fun onStart() {
        super.onStart()
        val model = ViewModelProvider(this)[GalleryViewModel::class.java]
        stopHearingHome = HomeAccount.observe(this) { model.homeChanged() }
    }

    override fun onStop() {
        stopHearingHome?.invoke()
        stopHearingHome = null
        // Behind another app or the screen off: the private album's key, opened by a move from
        // the viewer, is let go of with everything decoded from it.
        ViewModelProvider(this)[GalleryViewModel::class.java].let {
            it.vault.lock()
            it.decoder.forgetPrivate()
        }
        super.onStop()
    }

    override fun onPause() {
        turner.pause()
        super.onPause()
    }

    private companion object {
        val SHOW = setOf(
            Intent.ACTION_VIEW,
            // What a camera sends from its "last photo" thumbnail; the older spelling is what
            // Open Camera still uses first.
            "com.android.camera.action.REVIEW",
            MediaStore.ACTION_REVIEW,
        )

        /** Asked by Lens: open on every picture on the phone in one pile, newest first. */
        const val ALL_PICTURES = "com.wanderwildwood.garo.action.ALL_PICTURES"
    }
}

@Composable
private fun Outside(uri: Uri, onBack: () -> Unit, viewModel: GalleryViewModel = viewModel()) {
    val picture: Picture = remember(uri) { viewModel.outside(uri) }
    ViewerScreen(
        pictures = listOf(picture),
        startIndex = 0,
        decoder = viewModel.decoder,
        canDelete = false,
        onIndex = {},
        onBack = onBack,
        onDelete = {},
    )
}

/**
 * The gallery: folders, a folder's pictures, one picture.
 *
 * With [lookFor] set it was opened on a particular picture by another app, and goes straight to
 * that picture inside its folder; [onLeave] then takes the place of going back up the folders.
 *
 * With [everything] set it was opened by the camera on all the pictures at once: one pile of
 * every folder shown here, newest first whatever order the folders keep, and back from the pile
 * is [onLeave], back to the camera.
 */
@Composable
private fun Gallery(
    lookFor: ((Picture) -> Boolean)? = null,
    handed: Uri? = null,
    everything: Boolean = false,
    onLeave: () -> Unit = {},
    viewModel: GalleryViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ask = rememberAsk(viewModel)
    RefreshOnResume(viewModel)

    // Where the reader is. Kept as plain keys so a turn of the phone or a trip to the share
    // sheet brings them back to the same picture rather than the top of the app.
    var folderKey by rememberSaveable { mutableStateOf<String?>(if (everything) Arrange.EVERYTHING else null) }
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var receiving by rememberSaveable { mutableStateOf(false) }
    var found by rememberSaveable { mutableStateOf(lookFor == null) }
    var notFound by rememberSaveable { mutableStateOf(false) }
    // Opened on one picture, then gone on from it to its folder: from here it is the whole
    // gallery, and back walks up through it rather than straight out to the app that asked.
    var browsing by rememberSaveable { mutableStateOf(false) }
    // Pictures marked in a folder to be deleted together. A hold starts it; it lasts while
    // the folder is open, and leaving the folder lets them go.
    var marked by rememberSaveable { mutableStateOf(LongArray(0)) }
    // The Nextcloud folder browsing started from: back walks up the folders to it, then out.
    var cloudFrom by rememberSaveable { mutableStateOf<String?>(null) }
    // An edited copy just saved, by its id in the index, to be turned to once the index has it,
    // in whatever folder the reader saved it to; and whether the viewer should say it was saved.
    var savedCopy by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedNote by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val markedSet = remember(marked) { marked.toSet() }

    // A backup is a copy of each picture as taken, the place it was taken included, which
    // Android lets through only with this permission. It belongs to the photos permission
    // already given, so Android grants it without asking; only the backup reads with it.
    // Asked whenever the gallery opens with backing up on, not only in settings, so a backup
    // turned on before the permission existed keeps the place from its next run.
    val askOriginals = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(state.backup.on, state.access) {
        val mayReadOriginals = context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (handed == null && state.access == Access.GRANTED && state.backup.on && !mayReadOriginals) {
            askOriginals.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    // Turned sideways the grid keeps its squares about the size they are upright, so more go across.
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val perRow = if (wide) (state.choices.perRow * 7 + 2) / 4 else state.choices.perRow

    val foldersList = rememberLazyListState()
    val gridList = rememberLazyListState()

    // Find the handed picture once the index has been read.
    LaunchedEffect(state.reading, state.folders, state.access) {
        if (found || state.reading || state.access != Access.GRANTED) return@LaunchedEffect
        // In its own folder, not the pile of everything, so "Show in Files" and the turns either
        // side are about the folder it came from.
        for (f in state.folders.filter { it.key != Arrange.ALL }) {
            val i = f.pictures.indexOfFirst { lookFor?.invoke(it) == true }
            if (i >= 0) {
                folderKey = f.key
                viewing = i
                gridList.requestScrollToItem(i / perRow)
                found = true
                return@LaunchedEffect
            }
        }
        // In the index but not a picture this shows — a pending one, say. Show it alone.
        found = true
        notFound = true
    }
    // Without the permission, a handed picture is still shown, on its own, from the reading
    // grant the handing app gave with it — a request to see one photo is not the moment to
    // stop and ask for all of them.
    val noAccess = !state.reading && state.access != Access.GRANTED
    if (handed != null && (notFound || (lookFor != null && !found && noAccess))) {
        Outside(handed, onBack = onLeave)
        return
    }

    // The phone, not this app, asks whether to delete: on Android 11 and later a picture the
    // camera made belongs to the camera, and only the system's own question can give it up.
    // That makes it a dialog, which the house style otherwise avoids, but it is the phone's.
    var deleting by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // A picture just sealed into the private album, by its name there, while the phone asks
    // whether its original may go. Kept through a turn of the phone: an answer of no deletes it.
    var sealedCopy by rememberSaveable { mutableStateOf<String?>(null) }
    var privateNote by remember { mutableStateOf<Int?>(null) }
    var toldAboutPrivate by remember { mutableStateOf(viewModel.vault.told) }
    val delete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val gone = deleting
        deleting = emptyList()
        val deleted = result.resultCode == Activity.RESULT_OK
        if (deleted && gone.isNotEmpty()) {
            viewModel.deleted(gone)
            marked = LongArray(0)
        }
        // A move to private: the private copy stays only if the original went, so there are never two.
        sealedCopy?.let { id ->
            sealedCopy = null
            if (deleted) {
                viewModel.vault.told = true
                toldAboutPrivate = true
                privateNote = R.string.private_moved
            } else {
                scope.launch(Dispatchers.IO) { viewModel.vault.remove(id) }
            }
        }
    }
    // One question from the phone for all of them, however many.
    val askToDelete: (List<Uri>) -> Unit = { uris ->
        deleting = uris
        val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
        delete.launch(IntentSenderRequest.Builder(request.intentSender).build())
    }
    val moveToPrivate = rememberMoveToPrivate(
        vault = viewModel.vault,
        onSealed = { picture, id ->
            sealedCopy = id
            askToDelete(listOf(picture.uri))
        },
        onNote = { privateNote = it },
    )

    // A Nextcloud folder is made from its listing as last read, and stands in for one before that.
    val cloudPath = Cloud.pathOf(folderKey)
    val cloudListing = cloudPath?.let { state.cloud.listings[it] }
    val cloudRoot = stringResource(R.string.folders_nextcloud)
    val cloudFolder = remember(cloudPath, cloudListing, state.choices.pictureOrder, state.cloud.on) {
        if (cloudPath != null && state.cloud.on) viewModel.cloudFolder(cloudPath, cloudRoot) else null
    }
    // The camera's pile: made here rather than taken from the list, where the all-pictures row
    // may be hidden, is left out with one folder, and follows the order chosen in settings.
    val pileLabel = stringResource(R.string.folders_all)
    val pile = remember(everything, state.folders) {
        if (!everything) null else Arrange.everything(state.folders, pileLabel)
    }
    val folder = pile?.takeIf { folderKey == Arrange.EVERYTHING && state.access == Access.GRANTED }
        ?: state.folders.firstOrNull { it.key == folderKey }
        ?: state.albums.firstOrNull { it.key == folderKey }
        ?: cloudFolder?.folder
    // Rows above the pictures in the grid: a Nextcloud folder's own folders.
    val rowsAbove = cloudFolder?.folders?.size ?: 0

    // A swipe down at the top of a list fed from Immich asks it again, and says so in a line.
    // The phone's own folders are read again on every return to the app, so with no server set
    // the folders list has nothing a pull would add.
    val albumPull = rememberPull { folderKey?.let { viewModel.pullAlbum(it) } ?: state.server }
    val foldersPull = rememberPull { viewModel.pullFolders() }
    val cloudPull = rememberPull { Cloud.pathOf(folderKey)?.let { viewModel.pullCloud(it) } ?: Server.NONE }

    // An album's pictures are read from the server when it is opened, and again each time; so is
    // a Nextcloud folder's contents.
    LaunchedEffect(folderKey) {
        folderKey?.let { key -> if (state.albums.any { it.key == key }) viewModel.openAlbum(key) }
        Cloud.pathOf(folderKey)?.let { viewModel.openCloud(it) }
    }

    // A folder emptied from outside — every picture deleted elsewhere — has nothing left to show.
    // Asked of the state as it is when the effect runs, not of the folder this composition saw:
    // the search above sets a folder in the same frame, and the folder seen here is still the
    // one from before it, which would undo the search as soon as it succeeded.
    LaunchedEffect(folderKey, folder, state.reading) {
        val key = folderKey
        if (key != null && key != Arrange.EVERYTHING && key != Arrange.PRIVATE && !state.reading && found && state.folders.none { it.key == key } && state.albums.none { it.key == key } &&
            // A Nextcloud folder stays open until signing out takes it away.
            (Cloud.pathOf(key) == null || !state.cloud.on)
        ) {
            folderKey = null
            viewing = null
        }
    }

    when {
        receiving -> ReceiveByTapScreen(onClose = { receiving = false })

        settingsOpen -> {
            BackHandler { settingsOpen = false }
            // The worker writes its record from outside; read it fresh whenever settings show.
            LaunchedEffect(Unit) { viewModel.readBackup() }
            SettingsScreen(
                choices = state.choices,
                onChoose = viewModel::choose,
                onClose = { settingsOpen = false },
                serverAddress = state.serverAddress,
                hasKey = state.hasKey,
                onServer = viewModel::setServer,
                onKey = viewModel::setKey,
                onForgetServer = viewModel::forgetServer,
                savedKey = viewModel::savedKey,
                backup = state.backup,
                onBackup = viewModel::setBackup,
                onBackupWhen = viewModel::setBackupWhen,
                onBackUpNow = viewModel::backUpNow,
                onBackupFolders = viewModel::setBackupFolders,
                onPage = viewModel::readBackup,
                nextcloud = state.nextcloud,
                nextcloudActions = viewModel,
                onBackupTo = viewModel::setBackupTo,
                hidden = state.hidden,
                onShowFolder = viewModel::showFolder,
                onReceive = if (android.nfc.NfcAdapter.getDefaultAdapter(context) != null) ({ receiving = true }) else null,
            )
        }

        // Kept apart from everything above: its own lock, its own grid and viewer.
        folderKey == Arrange.PRIVATE -> PrivateAlbumScreen(
            vault = viewModel.vault,
            decoder = viewModel.decoder,
            perRow = perRow,
            onBack = { folderKey = null },
            onRestored = viewModel::refresh,
        )

        folder != null && viewing != null -> {
            // The edited copy, in this folder (the viewer turns to it) or another (go there).
            LaunchedEffect(savedCopy, state.folders) {
                val id = savedCopy ?: return@LaunchedEffect
                if (folder.pictures.any { it.id == id }) return@LaunchedEffect
                for (f in state.folders.filter { it.key != Arrange.ALL && it.key != Arrange.EVERYTHING }) {
                    val i = f.pictures.indexOfFirst { it.id == id }
                    if (i >= 0) {
                        folderKey = f.key
                        viewing = i
                        savedNote = true
                        savedCopy = null
                        return@LaunchedEffect
                    }
                }
            }
            // Back in the grid with the row holding that picture in view.
            val toGrid: () -> Unit = {
                savedNote = false
                savedCopy = null
                viewing?.let { i ->
                    val row = i / perRow + rowsAbove
                    val shown = gridList.layoutInfo.visibleItemsInfo.map { it.index }
                    if (row !in shown) gridList.requestScrollToItem(row)
                }
                viewing = null
            }
            val closeViewer: () -> Unit = { if (lookFor != null && !browsing) onLeave() else toGrid() }
            BackHandler(onBack = closeViewer)
            // A folder of its own each: going to another folder for a saved copy starts there afresh.
            key(folder.key) { ViewerScreen(
                pictures = folder.pictures,
                startIndex = viewing ?: 0,
                decoder = viewModel.decoder,
                canDelete = !folder.remote,
                onIndex = { viewing = it },
                onBack = closeViewer,
                onDelete = { picture -> askToDelete(listOf(picture.uri)) },
                onTitle = {
                    browsing = true
                    toGrid()
                },
                // A copy saved from Nextcloud is a new picture on the phone: read the index again.
                onSaved = viewModel::refresh,
                // An edited copy: find it in the index, read the index again, and turn to it.
                onEdited = { saved, since ->
                    scope.launch {
                        val id = withContext(Dispatchers.IO) { SavedCopy.find(context, saved, since) }
                        if (id != null) {
                            savedCopy = id
                            viewModel.refresh()
                        }
                    }
                },
                justSaved = savedNote,
                turnTo = savedCopy?.takeIf { id -> folder.pictures.any { it.id == id } },
                onMoveToPrivate = if (folder.remote) null else moveToPrivate,
                warnBeforeMove = !toldAboutPrivate,
                note = privateNote,
                onNoteSaid = { privateNote = null },
            ) }
        }

        folder != null -> {
            fun toggle(picture: Picture) {
                marked = if (picture.id in markedSet) marked.filter { it != picture.id }.toLongArray() else marked + picture.id
            }
            // Back lets go of the marks first, then leaves the folder: a Nextcloud folder for the
            // one above it, as far as the one browsing started from.
            val up: () -> Unit = {
                when {
                    markedSet.isNotEmpty() -> marked = LongArray(0)
                    cloudPath != null && cloudPath != cloudFrom.orEmpty() && cloudPath.startsWith(cloudFrom.orEmpty()) -> {
                        folderKey = Cloud.folderKey(Cloud.parentOf(cloudPath))
                        gridList.requestScrollToItem(0)
                    }
                    folderKey == Arrange.EVERYTHING -> onLeave()
                    else -> folderKey = null
                }
            }
            BackHandler(onBack = up)
            GridScreen(
                folder = folder,
                perRow = perRow,
                decoder = viewModel.decoder,
                listState = gridList,
                onBack = up,
                // While anything is marked a tap marks or unmarks; otherwise it opens the picture.
                onOpen = { i -> if (markedSet.isNotEmpty()) toggle(folder.pictures[i]) else viewing = i },
                // An album's pictures are on the server, not the phone's to delete.
                onHold = if (folder.remote) null else ({ i -> toggle(folder.pictures[i]) }),
                chosen = markedSet,
                // "Delete 3" in the bar once anything is marked: words, saying how many will go.
                actions = {
                    if (markedSet.isNotEmpty()) {
                        TextMMD(
                            text = stringResource(R.string.grid_delete, markedSet.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable { askToDelete(folder.pictures.filter { it.id in markedSet }.map { it.uri }) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                },
                // Only an answer that went wrong says so; until then it is being read, including
                // the frame before the reading has started, which would otherwise flash an error.
                note = when {
                    !folder.remote -> null
                    cloudPath != null -> {
                        val answer = state.cloud.answers[cloudPath]
                        val reading = cloudPath in state.cloud.opening
                        stringResource(
                            when {
                                !reading && answer == Server.REFUSED -> R.string.cloud_refused
                                !reading && answer == Server.UNREACHABLE && cloudFolder?.read != true -> R.string.cloud_unreachable
                                cloudFolder?.read == true -> R.string.cloud_empty
                                else -> R.string.cloud_reading
                            },
                        )
                    }
                    folder.key !in state.opening && state.server == Server.REFUSED -> stringResource(R.string.immich_refused)
                    folder.key !in state.opening && state.server == Server.UNREACHABLE -> stringResource(R.string.immich_unreachable)
                    else -> stringResource(R.string.immich_reading_album)
                },
                onPullAtTop = when {
                    cloudPath != null -> cloudPull::pull
                    folder.remote -> albumPull::pull
                    else -> null
                },
                pulled = if (cloudPath != null) cloudPull.pulled else albumPull.pulled.takeIf { folder.remote },
                pullFrom = if (cloudPath != null) PullFrom.NEXTCLOUD else PullFrom.IMMICH,
                subfolders = cloudFolder?.folders.orEmpty(),
                onSubfolder = { sub ->
                    folderKey = Cloud.folderKey(sub.path)
                    gridList.requestScrollToItem(0)
                },
            )
        }

        // Opened on one picture and still looking for it: nothing yet, rather than the folders
        // flashing up for a frame before the picture replaces them.
        !found && state.access == Access.GRANTED -> Unit

        else -> FoldersScreen(
            state = state,
            decoder = viewModel.decoder,
            listState = foldersList,
            onOpen = {
                if (it.key != folderKey) gridList.requestScrollToItem(0)
                folderKey = it.key
                marked = LongArray(0)
            },
            onSettings = { settingsOpen = true },
            onAllow = ask,
            onAppSettings = { openAppSettings(context) },
            onHide = { viewModel.hideFolder(it.key, it.label) },
            onPullAtTop = if (state.server != Server.NONE || state.cloud.on) foldersPull::pull else null,
            pulled = foldersPull.pulled,
            pullFrom = when {
                state.server != Server.NONE && state.cloud.on -> PullFrom.BOTH
                state.cloud.on -> PullFrom.NEXTCLOUD
                else -> PullFrom.IMMICH
            },
            onOpenPrivate = {
                folderKey = Arrange.PRIVATE
                marked = LongArray(0)
            },
            privateHeld = remember(state.folders) { viewModel.vault.count() > 0 },
            onOpenCloud = { path ->
                cloudFrom = path
                if (Cloud.folderKey(path) != folderKey) gridList.requestScrollToItem(0)
                folderKey = Cloud.folderKey(path)
                marked = LongArray(0)
            },
        )
    }
}

/**
 * An address that points into this app's own private storage: a file: path into its data, or a
 * content: address served by one of its own providers (the copies kept for sharing). Another
 * app may hand any address; one into the app's own data is never opened for it, since the app
 * could read what the sender cannot.
 */
internal fun isOwnPrivateFile(context: android.content.Context, uri: Uri): Boolean {
    if (uri.scheme == "content") return isOwnAuthority(uri.authority, context.packageName)
    if (uri.scheme != "file") return false
    val path = uri.path ?: return true
    val own = runCatching { java.io.File(context.applicationInfo.dataDir).canonicalPath }.getOrNull() ?: return true
    val file = runCatching { java.io.File(path).canonicalPath }.getOrNull() ?: return true
    return file == own || file.startsWith("$own/")
}

/**
 * A content: authority belonging to this app: its own package name, or one below it
 * (`<package>.files`, `<package>.darkmodeinit`). Compared without case, as Android resolves them.
 */
internal fun isOwnAuthority(authority: String?, packageName: String): Boolean {
    val a = authority?.substringAfterLast('@')?.lowercase() ?: return false
    val own = packageName.lowercase()
    return a == own || a.startsWith("$own.")
}
