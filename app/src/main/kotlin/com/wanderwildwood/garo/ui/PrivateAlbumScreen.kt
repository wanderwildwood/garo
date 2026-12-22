package com.wanderwildwood.garo.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.compose.BackHandler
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
import com.wanderwildwood.garo.MainActivity
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.media.Arrange
import com.wanderwildwood.garo.media.Decoder
import com.wanderwildwood.garo.media.Folder
import com.wanderwildwood.garo.media.Picture
import com.wanderwildwood.garo.media.PrivateAlbum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.Cipher

/** What the private viewer offers in place of Share, Edit and the phone's Delete. */
class SealedActions(val onMoveBack: (Picture) -> Unit, val onDelete: (Picture) -> Unit)

/** Where the album stands, as the screen shows it. */
private enum class Shut { ASKING, LOCKED, OPEN, NO_SCREEN_LOCK, LOST }

/**
 * The private album: asks for the phone's screen lock (or a finger, see [rememberUnlock]), then shows its pictures as any folder,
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

    val unlock = rememberUnlock(vault)
    fun askLock() = unlock { result ->
        scope.launch {
            if (result == Unlocked.OPEN) reload()
            shut = when (result) {
                Unlocked.OPEN -> Shut.OPEN
                Unlocked.NO_SCREEN_LOCK -> Shut.NO_SCREEN_LOCK
                Unlocked.LOST -> Shut.LOST
                Unlocked.REFUSED, Unlocked.FAILED -> Shut.LOCKED
            }
        }
    }

    // Every way in asks for the screen lock, even when a move has just opened the key: the
    // album is locked whenever it is not on screen.
    LaunchedEffect(Unit) {
        if (shut == Shut.ASKING) {
            lockNow()
            askLock()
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

/** How an unlock ended. */
enum class Unlocked { OPEN, REFUSED, NO_SCREEN_LOCK, LOST, FAILED }

/**
 * Unlocking the album: the phone's own screen lock, asked for by Android's prompt with the
 * keystore's cipher in hand, so that entering it unlocks the key for that one use. The album's
 * key is opened with it and held until the album locks again. Already open: nothing is asked.
 *
 * Where a finger can open the album it is asked for first, with a button for the screen lock. A
 * finger that is not read, or not good for the key any more, leads to the screen lock too.
 */
@Composable
fun rememberUnlock(vault: PrivateAlbum): ((Unlocked) -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.private_unlock_title)
    val useScreenLock = stringResource(R.string.private_use_screen_lock)
    val hold: (Boolean) -> Unit = { held -> (context.findActivity() as? MainActivity)?.holdTurning(held) }
    return remember(vault, title, useScreenLock, context) {
        fun ask(byFinger: Boolean, done: (Unlocked) -> Unit) {
            scope.launch {
                when (val opening = withContext(Dispatchers.IO) { runCatching { vault.begin(byFinger) }.onFailure(::logged).getOrNull() }) {
                    null -> done(Unlocked.FAILED)
                    PrivateAlbum.Opening.Open -> done(Unlocked.OPEN)
                    PrivateAlbum.Opening.NoScreenLock -> done(Unlocked.NO_SCREEN_LOCK)
                    PrivateAlbum.Opening.Lost -> done(Unlocked.LOST)
                    is PrivateAlbum.Opening.Ask -> prompt(context, title, null, opening.cipher, hold) { answer ->
                        when (answer) {
                            Answer.YES -> scope.launch {
                                val opened = withContext(Dispatchers.IO) { runCatching { vault.finish(opening) }.onFailure(::logged).isSuccess }
                                done(if (opened) Unlocked.OPEN else Unlocked.FAILED)
                                // After the pictures are on their way: nobody waits for it.
                                if (opened) withContext(Dispatchers.IO) { runCatching { vault.keepForFinger() }.onFailure(::logged) }
                            }
                            Answer.NO, Answer.UNREAD -> done(Unlocked.REFUSED)
                            Answer.NOT_ASKED -> done(Unlocked.FAILED)
                        }
                    }
                    is PrivateAlbum.Opening.AskFinger -> prompt(context, title, useScreenLock, opening.cipher, hold) { answer ->
                        when (answer) {
                            Answer.YES -> scope.launch {
                                val opened = withContext(Dispatchers.IO) { runCatching { vault.finishFinger(opening) }.onFailure(::logged).getOrDefault(false) }
                                if (opened) done(Unlocked.OPEN) else ask(byFinger = false, done)
                            }
                            Answer.NO -> done(Unlocked.REFUSED)
                            Answer.UNREAD, Answer.NOT_ASKED -> ask(byFinger = false, done)
                        }
                    }
                }
            }
        }
        val unlock: ((Unlocked) -> Unit) -> Unit = { done -> ask(byFinger = true, done) }
        unlock
    }
}

/** What came of Android's prompt. */
private enum class Answer {
    YES,
    /** Backed out of, or left standing. */
    NO,
    /** The screen lock was asked for instead, or the sensor gave up (too many tries, a fault). */
    UNREAD,
    /** The prompt never came up. */
    NOT_ASKED,
}

/**
 * Android's own prompt for [cipher]: for a finger, with [useScreenLock] on the button that leaves
 * it for the screen lock, or for the screen lock alone when that is null.
 */
private fun prompt(
    context: Context,
    title: String,
    useScreenLock: String?,
    cipher: Cipher,
    hold: (Boolean) -> Unit,
    onAnswer: (Answer) -> Unit,
) {
    fun answered(answer: Answer) {
        hold(false)
        onAnswer(answer)
    }
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answered(Answer.YES)

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = answered(
            when (errorCode) {
                BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT,
                -> Answer.NO
                else -> Answer.UNREAD
            },
        )
    }
    // Turning the phone while the passcode is typed must not rebuild the screen
    // under the prompt: its answer would come back to nobody, and the move be lost.
    hold(true)
    val asked = runCatching {
        BiometricPrompt.Builder(context)
            .setTitle(title)
            .apply {
                if (useScreenLock != null) {
                    setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    setNegativeButton(useScreenLock, context.mainExecutor) { _, _ -> answered(Answer.UNREAD) }
                    // The finger is the answer; no second press to confirm it.
                    setConfirmationRequired(false)
                } else {
                    // The screen lock alone, and no Cancel button of its own: Back cancels.
                    setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                }
            }
            .build()
            .authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), context.mainExecutor, callback)
    }.onFailure(::logged).isSuccess
    if (!asked) answered(Answer.NOT_ASKED)
}

/**
 * Moving a picture on the phone into the private album, from the viewer. Unlocks the album when
 * it is locked (once: further moves go straight on until it locks again), seals the picture and
 * checks it, then hands it to [onSealed] for the phone to be asked to delete the original.
 * Anything that went wrong goes to [onNote].
 */
@Composable
fun rememberMoveToPrivate(
    vault: PrivateAlbum,
    onSealed: (Picture, String) -> Unit,
    onNote: (Int) -> Unit,
): (Picture) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sealed by rememberUpdatedState(onSealed)
    val note by rememberUpdatedState(onNote)
    val unlock = rememberUnlock(vault)

    fun seal(picture: Picture) {
        scope.launch {
            val id = withContext(Dispatchers.IO) { runCatching { vault.seal(context.contentResolver, picture) }.onFailure { logged(it, withMessage = false) }.getOrNull() }
            if (id != null) sealed(picture, id) else note(R.string.private_move_failed)
        }
    }
    return { picture ->
        unlock { result ->
            when (result) {
                Unlocked.OPEN -> seal(picture)
                // Backed out of the prompt: nothing to say, nothing moved.
                Unlocked.REFUSED -> Unit
                Unlocked.NO_SCREEN_LOCK -> note(R.string.private_need_screen_lock_short)
                Unlocked.LOST -> note(R.string.private_lost_short)
                Unlocked.FAILED -> note(R.string.private_move_failed)
            }
        }
    }
}

// Why an unlock or a move failed, for a bug report read with adb. A move's failure says only its
// kind: its message could carry the picture's path.
private fun logged(e: Throwable, withMessage: Boolean = true) {
    android.util.Log.w("Private", e.javaClass.name + if (withMessage) ": " + e.message else "")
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
