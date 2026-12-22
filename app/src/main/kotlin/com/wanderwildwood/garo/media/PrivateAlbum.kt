package com.wanderwildwood.garo.media

import android.app.KeyguardManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.max

/**
 * The private album: pictures moved out of the phone's storage into this app's own, sealed.
 *
 * Nothing else on the phone can see them: they are gone from the media index, so no other app,
 * no file manager and no backup (which reads only the index) finds them. Uninstalling the app
 * deletes them with the rest of its data.
 *
 * Each picture is sealed with the album's key, AES-256-GCM. That key is itself sealed by one in
 * the phone's keystore which works only for the one use the screen lock has just been entered
 * for. The album's key is opened once when the album is unlocked and held in memory until it
 * locks again, so turning through the pictures costs no trip to the keystore each; the
 * keystore's own key never leaves it. Decrypted pictures are only ever held in memory, never written out.
 *
 * Where a fingerprint is registered, a copy of the album's key is kept for it as well
 * ([FingerKey]), made after the screen lock was entered. The screen lock always opens the album;
 * the finger is a shorter way in.
 */
class PrivateAlbum(private val context: Context) {

    private val dir = File(context.filesDir, "private")
    private val keyFile = File(dir, "album.key")
    private val finger = FingerKey(context, File(dir, "album.finger"))
    private val random = SecureRandom()

    @Volatile private var key: ByteArray? = null

    /** Opened with the screen lock this time, not a finger: only then is a copy made for the finger. */
    private var byScreenLock = false

    /** One copy for the finger at a time. Its own lock: making one can take seconds, and [lock] must not wait. */
    private val making = Any()

    /** Goes up each time the album locks, so a picture decoded just before is not kept after. */
    @Volatile var generation: Int = 0
        private set

    val isOpen: Boolean get() = key != null

    /** Where unlocking stands; see [begin]. */
    sealed interface Opening {
        data object Open : Opening
        /** The phone has no screen lock: there is nothing to unlock with. */
        data object NoScreenLock : Opening
        /** The screen lock was taken off since, and Android threw the keystore's key away with it. */
        data object Lost : Opening
        /**
         * The screen lock is to be asked for with [cipher], which it unlocks for this one use,
         * and then [finish] called. [sealed] is the album's key to open; null when it is being made.
         */
        class Ask internal constructor(val cipher: Cipher, internal val sealed: ByteArray?) : Opening
        /**
         * A finger is to be asked for with [cipher], and then [finishFinger] called. Whoever would
         * rather enter the screen lock, or whose finger is not read, goes back to [begin] without it.
         */
        class AskFinger internal constructor(val cipher: Cipher, internal val sealed: ByteArray) : Opening
    }

    fun hasScreenLock(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** How many pictures are in the album, read from the names alone: no key needed. */
    fun count(): Int = pictureFiles().size

    /**
     * The first half of unlocking: a cipher from the keystore, ready to open the album's key (or
     * to seal a new one, the first time), which works only once the screen lock has been entered
     * for it. Per use, not for a while after: a time window trusts the phone's clocks to agree,
     * and after a long sleep a Kompakt's do not.
     *
     * With [byFinger], a finger is asked for instead where one can open the album. That is only
     * offered while the screen lock can open it too.
     */
    @Synchronized
    fun begin(byFinger: Boolean): Opening {
        if (key != null) return Opening.Open
        if (!hasScreenLock()) return Opening.NoScreenLock
        val opening = beginScreenLock()
        if (!byFinger || opening !is Opening.Ask || opening.sealed == null) return opening
        val ready = finger.ready() ?: return opening
        return Opening.AskFinger(ready.cipher, ready.sealed)
    }

    private fun beginScreenLock(): Opening {
        return try {
            ask()
        } catch (_: KeyPermanentlyInvalidatedException) {
            // No pictures yet: nothing lost, start again. Otherwise they cannot be opened now.
            if (count() > 0) return Opening.Lost
            keyFile.delete()
            ask()
        }
    }

    private fun ask(): Opening {
        val store = keyStore()
        val sealer = store.getKey(ALIAS, null) as? SecretKey
        if (keyFile.exists() && sealer != null) {
            val framed = Sealed.unframe(keyFile.readBytes())
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, sealer, GCMParameterSpec(Sealed.TAG_BITS, framed.nonce))
            return Opening.Ask(cipher, framed.body)
        }
        // A key gone while pictures remain: those pictures are lost, and a new key would only hide it.
        if (count() > 0) return Opening.Lost
        // Starting afresh: a new key in the keystore as well, made the way it is made now.
        finger.forget()
        keyFile.delete()
        runCatching { store.deleteEntry(ALIAS) }
        val fresh = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    // 0: the screen lock is asked for each use of the key, which is once an unlock.
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .build(),
            )
            generateKey()
        }
        val cipher = Cipher.getInstance(TRANSFORM)
        // The keystore picks the nonce itself.
        cipher.init(Cipher.ENCRYPT_MODE, fresh)
        return Opening.Ask(cipher, null)
    }

    /** The second half: the screen lock has been entered for [ask]'s cipher. Opens (or makes) the album's key. */
    @Synchronized
    fun finish(ask: Opening.Ask) {
        val cipher = ask.cipher
        cipher.updateAAD(Sealed.aad(Sealed.KEY, ALIAS))
        val body = ask.sealed
        key = if (body != null) {
            cipher.doFinal(body)
        } else {
            val fresh = ByteArray(32).also(random::nextBytes)
            val sealed = Sealed.frame(Sealed.KEY, cipher.iv, cipher.doFinal(fresh))
            dir.mkdirs()
            writeWhole(keyFile, sealed)
            fresh
        }
        byScreenLock = true
    }

    /**
     * The second half with a finger: it has been read for [ask]'s cipher. False when the copy kept
     * for the finger did not open after all: it is let go of, and the screen lock is to be asked for.
     */
    @Synchronized
    fun finishFinger(ask: Opening.AskFinger): Boolean {
        val opened = runCatching {
            val payload = ask.cipher.doFinal(ask.sealed)
            try {
                FingerKey.key(payload, keyFile.readBytes())
            } finally {
                payload.fill(0)
            }
        }.getOrNull()
        if (opened == null) {
            finger.forget()
            return false
        }
        key = opened
        byScreenLock = false
        return true
    }

    /**
     * Keeps a copy of the album's key for the finger, when a finger is registered and there is no
     * copy it could open: the first time, and after a finger was added to the phone. Does nothing
     * unless the album was opened with the screen lock and still is open. Slow, so not on the main
     * thread; if it fails, or stops half way, the next unlock with the screen lock tries again.
     */
    fun keepForFinger() {
        synchronized(making) {
            if (finger.ready() != null) return
            val payload = payloadForFinger() ?: return
            try {
                finger.make(payload, ::writeWhole)
            } finally {
                payload.fill(0)
            }
        }
    }

    @Synchronized
    private fun payloadForFinger(): ByteArray? {
        val k = key ?: return null
        return if (byScreenLock) FingerKey.payload(k, keyFile.readBytes()) else null
    }

    /** Forgets the album's key. Everything decoded from it is to be forgotten too ([generation]). */
    @Synchronized
    fun lock() {
        key?.fill(0)
        key = null
        byScreenLock = false
        generation++
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun need(): ByteArray = key ?: throw IllegalStateException("locked")

    private fun pictureFile(id: String): File {
        require(Sealed.isId(id)) { "not a private picture's name" }
        return File(dir, "$id$PICTURE")
    }

    private fun infoFile(id: String): File {
        require(Sealed.isId(id)) { "not a private picture's name" }
        return File(dir, "$id$INFO")
    }

    private fun pictureFiles(): List<File> =
        dir.listFiles { f -> f.name.endsWith(PICTURE) && Sealed.isId(f.name.removeSuffix(PICTURE)) }?.toList().orEmpty()

    /** Every picture in the album, newest first. The album has to be open. */
    fun pictures(label: String): List<Picture> {
        val k = need()
        return pictureFiles().mapNotNull { f ->
            val id = f.name.removeSuffix(PICTURE)
            runCatching { Sealed.Meta.decode(Sealed.open(k, Sealed.INFO, id, infoFile(id).readBytes())) }.getOrNull()?.let { m ->
                Picture(
                    id = Sealed.number(id),
                    name = m.name,
                    folderKey = Arrange.PRIVATE,
                    folderName = label,
                    // No folder on the phone: nothing to show in Files.
                    path = null,
                    volume = null,
                    taken = m.taken,
                    modified = m.modified,
                    size = m.size,
                    width = m.width,
                    height = m.height,
                    mime = m.mime,
                    sealed = id,
                )
            }
        }.sortedByDescending { it.`when` }
    }

    /** The picture's bytes, as they were on the phone. */
    fun read(id: String): ByteArray = Sealed.open(need(), Sealed.PICTURE, id, pictureFile(id).readBytes())

    /** The small picture kept for the grid, or null when there is none. */
    fun thumbnail(id: String): ByteArray? =
        Sealed.Meta.decode(Sealed.open(need(), Sealed.INFO, id, infoFile(id).readBytes())).thumbnail.takeIf { it.isNotEmpty() }

    private fun meta(id: String): Sealed.Meta = Sealed.Meta.decode(Sealed.open(need(), Sealed.INFO, id, infoFile(id).readBytes()))

    /**
     * Seals a picture from the phone into the album and checks it reads back the same, byte for
     * byte. The original is left where it is: deleting it is the phone's question to ask. Returns
     * the new name; throws, leaving nothing behind, if anything went wrong.
     */
    fun seal(resolver: ContentResolver, picture: Picture): String {
        val k = need()
        val bytes = resolver.openInputStream(picture.uri)?.use { it.readBytes() } ?: throw java.io.FileNotFoundException("no stream")
        val id = Sealed.newId(random)
        val meta = Sealed.Meta(
            name = picture.name,
            mime = picture.mime,
            taken = picture.taken,
            modified = picture.modified,
            width = picture.width,
            height = picture.height,
            size = bytes.size.toLong(),
            path = picture.path,
            thumbnail = smallCopy(bytes),
        )
        dir.mkdirs()
        try {
            writeWhole(infoFile(id), Sealed.seal(k, Sealed.INFO, id, meta.encode(), random))
            writeWhole(pictureFile(id), Sealed.seal(k, Sealed.PICTURE, id, bytes, random))
            // Read back from disk and compared, before anything is deleted on the strength of it.
            val back = read(id)
            check(back.size == bytes.size && Sealed.sha256(back).contentEquals(Sealed.sha256(bytes))) { "did not read back the same" }
            check(meta(id) == meta) { "details did not read back the same" }
        } catch (e: Exception) {
            remove(id)
            throw e
        }
        return id
    }

    /**
     * Puts a picture back on the phone, in the folder it came from where Android allows it, and
     * checks the copy there is the same before the private one is deleted. Returns the new picture.
     */
    fun restore(resolver: ContentResolver, id: String): Uri {
        val m = meta(id)
        val bytes = read(id)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, m.name)
            m.mime?.let { put(MediaStore.MediaColumns.MIME_TYPE, it) }
            put(MediaStore.MediaColumns.RELATIVE_PATH, Sealed.restoreTo(m.path))
            m.taken?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("not added")
        try {
            resolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: throw java.io.FileNotFoundException("no stream")
            val back = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw java.io.FileNotFoundException("no stream")
            check(back.size == bytes.size && Sealed.sha256(back).contentEquals(Sealed.sha256(bytes))) { "did not read back the same" }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        remove(id)
        return uri
    }

    /** Deletes a private picture for good. Needs no key: deleting reads nothing. */
    fun remove(id: String) {
        pictureFile(id).delete()
        infoFile(id).delete()
    }

    /** A small JPEG for the grid, so a page of it is not a page of whole photos decrypted and decoded. */
    private fun smallCopy(bytes: ByteArray): ByteArray = runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val longest = max(info.size.width, info.size.height)
            if (longest > THUMBNAIL_PX) {
                val scale = THUMBNAIL_PX.toFloat() / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrDefault(ByteArray(0))

    /** Whole or not at all: written beside, then renamed into place. */
    private fun writeWhole(file: File, bytes: ByteArray) {
        val part = File(file.path + ".part")
        try {
            part.outputStream().use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            check(part.renameTo(file)) { "not renamed" }
        } finally {
            part.delete()
        }
    }

    /** Whether the first move has been made: until then, moving says what uninstalling does. */
    var told: Boolean
        get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("told", false)
        set(v) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("told", v).apply()

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "garo-private"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val PICTURE = ".pic"
        const val INFO = ".info"
        const val THUMBNAIL_PX = 360
        const val PREFS = "private"
    }
}
