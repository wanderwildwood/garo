package com.wanderwildwood.garo.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.top_app_bar.TopAppBarMMD
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.media.Arrange
import com.wanderwildwood.garo.media.Decoder
import com.wanderwildwood.garo.media.Folder
import com.wanderwildwood.garo.media.Picture
import com.wanderwildwood.garo.media.PrivateAlbum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the private viewer offers in place of Share, Edit and the phone's Delete. */
class SealedActions(val onMoveBack: (Picture) -> Unit, val onDelete: (Picture) -> Unit)

/** Where the album stands, as the screen shows it. */
private enum class Shut { ASKING, LOCKED, OPEN, NO_SCREEN_LOCK, LOST }

/**
 * The private album: asks for the phone's screen lock, then shows its pictures as any folder,
 * and one picture as the viewer does.
 *
 * It locks again the moment it is left, or the app goes behind another: the key and every
 * picture decoded from it are let go of, and coming back asks for the screen lock again. While
 * it is on screen the window is secure, so it cannot be captured and shows blank in Recents.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateAlbumScreen(
    vault: PrivateAlbum,
    decoder: Decoder,
    perRow: Int,
    onBack: () -> Unit,
    /** A picture has gone back to the phone: the index is read again. */
    onRestored: () -> Unit,
) {
    SecureWindow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.private_title)
    var shut by remember { mutableStateOf(if (vault.hasScreenLock()) Shut.ASKING else Shut.NO_SCREEN_LOCK) }
    var pictures by remember { mutableStateOf<List<Picture>>(emptyList()) }
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    var note by remember { mutableStateOf<Int?>(null) }
    val gridList = rememberLazyListState()

    fun lockNow() {
        vault.lock()
        decoder.forgetPrivate()
        pictures = emptyList()
        viewing = null
    }

    suspend fun reload() {
        pictures = withContext(Dispatchers.IO) { vault.pictures(label) }
    }

    fun openWithKey() {
        scope.launch {
            shut = when (withContext(Dispatchers.IO) { vault.open() }) {
                PrivateAlbum.Opening.OPEN -> {
                    reload()
                    Shut.OPEN
                }
                PrivateAlbum.Opening.ASK -> Shut.LOCKED
                PrivateAlbum.Opening.NO_SCREEN_LOCK -> Shut.NO_SCREEN_LOCK
                PrivateAlbum.Opening.LOST -> Shut.LOST
            }
        }
    }

    val askLock = rememberScreenLock { entered -> if (entered) openWithKey() else shut = Shut.LOCKED }

    // Every way in asks for the screen lock, even inside the keystore's few minutes: the album
    // is locked whenever it is not on screen.
    LaunchedEffect(Unit) {
        if (shut == Shut.ASKING) {
            vault.lock()
            if (!askLock()) shut = Shut.LOCKED
        }
    }

    // Behind another app, or the screen off: locked, and asked for again on the way back.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && shut == Shut.OPEN) {
                lockNow()
                shut = Shut.LOCKED
            }
        }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    // Left: locked.
    DisposableEffect(Unit) { onDispose { lockNow() } }

    val folder = Folder(key = Arrange.PRIVATE, label = label, pictures = pictures)
    val shown = viewing
    if (shut == Shut.OPEN && shown != null && pictures.isNotEmpty()) {
        val toGrid: () -> Unit = { viewing = null }
        BackHandler(onBack = toGrid)
        ViewerScreen(
            pictures = pictures,
            startIndex = shown.coerceIn(0, pictures.lastIndex),
            decoder = decoder,
            canDelete = false,
            onIndex = { viewing = it },
            onBack = toGrid,
            onDelete = {},
            note = note,
            onNoteSaid = { note = null },
            sealed = SealedActions(
                onMoveBack = { picture ->
                    val id = picture.sealed ?: return@SealedActions
                    scope.launch {
                        val back = withContext(Dispatchers.IO) { runCatching { vault.restore(context.contentResolver, id) }.isSuccess }
                        if (back) {
                            decoder.forget(picture.uri)
                            reload()
                            onRestored()
                            note = R.string.private_moved_back
                        } else {
                            note = R.string.private_move_back_failed
                        }
                    }
                },
                onDelete = { picture ->
                    val id = picture.sealed ?: return@SealedActions
                    scope.launch {
                        withContext(Dispatchers.IO) { vault.remove(id) }
                        decoder.forget(picture.uri)
                        reload()
                    }
                },
            ),
        )
        return
    }

    BackHandler(onBack = onBack)
    if (shut == Shut.OPEN && pictures.isNotEmpty()) {
        GridScreen(
            folder = folder,
            perRow = perRow,
            decoder = decoder,
            listState = gridList,
            onBack = onBack,
            onOpen = { viewing = it },
            line = stringResource(R.string.private_uninstall_line),
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBarMMD(
                title = { TextMMD(text = label) },
                navigationIcon = { BarButton(Icons.Back, stringResource(R.string.grid_cd_back), onBack) },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (shut) {
                Shut.ASKING -> Unit
                Shut.LOCKED -> Explain(
                    text = stringResource(R.string.private_locked_explain),
                    button = stringResource(R.string.private_unlock),
                    onClick = { askLock() },
                )
                Shut.OPEN -> Explain(text = stringResource(R.string.private_empty))
                Shut.NO_SCREEN_LOCK -> Explain(text = stringResource(R.string.private_need_screen_lock))
                Shut.LOST -> Explain(text = stringResource(R.string.private_lost))
            }
        }
    }
}

/**
 * The phone's own screen lock, asked for on its own screen. The answer comes to [onAnswer]: true
 * once it has been entered. The function returned asks, and says false if it could not.
 */
@Composable
fun rememberScreenLock(onAnswer: (Boolean) -> Unit): () -> Boolean {
    val context = LocalContext.current
    val answer by rememberUpdatedState(onAnswer)
    val title = stringResource(R.string.private_unlock_title)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answer(it.resultCode == Activity.RESULT_OK)
    }
    return remember(launcher, title) {
        {
            @Suppress("DEPRECATION") // BiometricPrompt would be a new library for this one screen.
            val intent = context.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, null)
            intent != null && runCatching { launcher.launch(intent) }.isSuccess
        }
    }
}

/**
 * Moving a picture on the phone into the private album, from the viewer. Asks for the screen
 * lock when the keystore wants it, seals the picture and checks it, then hands it to [onSealed]
 * for the phone to be asked to delete the original. Anything that went wrong goes to [onNote].
 */
@Composable
fun rememberMoveToPrivate(
    vault: PrivateAlbum,
    onSealed: (Picture, String) -> Unit,
    onNote: (Int) -> Unit,
): (Picture) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<Picture?>(null) }
    // The picture to try again once the screen lock has been entered.
    var retry by remember { mutableStateOf<Picture?>(null) }
    val sealed by rememberUpdatedState(onSealed)
    val note by rememberUpdatedState(onNote)
    val ask = rememberScreenLock { entered ->
        val picture = waiting
        waiting = null
        if (entered) retry = picture
    }

    // Asked: true once the screen lock has been asked for this picture, so a refusal is not asked again.
    fun move(picture: Picture, asked: Boolean) {
        scope.launch {
            when (withContext(Dispatchers.IO) { vault.open() }) {
                PrivateAlbum.Opening.OPEN -> {
                    val id = withContext(Dispatchers.IO) {
                        // Outside the album its key is held only for this one move.
                        try {
                            runCatching { vault.seal(context.contentResolver, picture) }.getOrNull()
                        } finally {
                            vault.lock()
                        }
                    }
                    if (id != null) sealed(picture, id) else note(R.string.private_move_failed)
                }
                PrivateAlbum.Opening.ASK -> if (asked) {
                    note(R.string.private_move_failed)
                } else {
                    waiting = picture
                    if (!ask()) {
                        waiting = null
                        note(R.string.private_move_failed)
                    }
                }
                PrivateAlbum.Opening.NO_SCREEN_LOCK -> note(R.string.private_need_screen_lock_short)
                PrivateAlbum.Opening.LOST -> note(R.string.private_lost_short)
            }
        }
    }

    LaunchedEffect(retry) {
        val picture = retry ?: return@LaunchedEffect
        retry = null
        move(picture, asked = true)
    }
    return { picture -> move(picture, asked = false) }
}

/** No screenshots and a blank card in Recents while this is on screen; as before once it is left. */
@Composable
private fun SecureWindow() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
