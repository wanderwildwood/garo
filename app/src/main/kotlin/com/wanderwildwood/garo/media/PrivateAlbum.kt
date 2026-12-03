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
import android.security.keystore.UserNotAuthenticatedException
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
 * the phone's keystore which only works for a few minutes after the screen lock has been entered.
 * The album's key is opened once when the album is unlocked and held in memory until it locks
 * again, so turning through the pictures costs no trip to the keystore each; the keystore's
 * own key never leaves it. Decrypted pictures are only ever held in memory, never written out.
 */
class PrivateAlbum(private val context: Context) {

    private val dir = File(context.filesDir, "private")
    private val keyFile = File(dir, "album.key")
    private val random = SecureRandom()

    @Volatile private var key: ByteArray? = null

    /** Goes up each time the album locks, so a picture decoded just before is not kept after. */
    @Volatile var generation: Int = 0
        private set

    val isOpen: Boolean get() = key != null

    enum class Opening {
        OPEN,
        /** The screen lock has to be entered first. */
        ASK,
        /** The phone has no screen lock: there is nothing to unlock with. */
        NO_SCREEN_LOCK,
        /** The screen lock was taken off since, and Android threw the keystore's key away with it. */
        LOST,
    }

    fun hasScreenLock(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** How many pictures are in the album, read from the names alone: no key needed. */
    fun count(): Int = pictureFiles().size

    /** Opens the album's key, making it the first time; ASK when the screen lock is wanted first. */
    @Synchronized
    fun open(): Opening {
        if (key != null) return Opening.OPEN
        if (!hasScreenLock()) return Opening.NO_SCREEN_LOCK
        return try {
            key = if (keyFile.exists()) readKey() else makeKey()
            if (key == null) Opening.LOST else Opening.OPEN
        } catch (_: UserNotAuthenticatedException) {
            Opening.ASK
        } catch (_: KeyPermanentlyInvalidatedException) {
            // No pictures yet: nothing lost, start again. Otherwise they cannot be opened now.
            if (count() == 0) {
                keyFile.delete()
                runCatching { keyStore().deleteEntry(ALIAS) }
                Opening.ASK
            } else {
                Opening.LOST
            }
        }
    }

    /** Forgets the album's key. Everything decoded from it is to be forgotten too ([generation]). */
    @Synchronized
    fun lock() {
        key?.fill(0)
        key = null
        generation++
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun readKey(): ByteArray? {
        val sealer = keyStore().getKey(ALIAS, null) as? SecretKey ?: return null
        val framed = Sealed.unframe(keyFile.readBytes())
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, sealer, GCMParameterSpec(Sealed.TAG_BITS, framed.nonce))
        cipher.updateAAD(Sealed.aad(Sealed.KEY, ALIAS))
        return cipher.doFinal(framed.body)
    }

    private fun makeKey(): ByteArray? {
        // A key file gone while pictures remain: those pictures are lost, and a new key would
        // only hide it.
        if (count() > 0) return null
        val store = keyStore()
        val sealer = store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(AUTH_SECONDS, KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .build(),
            )
            generateKey()
        }
        val fresh = ByteArray(32).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORM)
        // The keystore picks the nonce itself.
        cipher.init(Cipher.ENCRYPT_MODE, sealer)
        cipher.updateAAD(Sealed.aad(Sealed.KEY, ALIAS))
        val sealed = Sealed.frame(Sealed.KEY, cipher.iv, cipher.doFinal(fresh))
        dir.mkdirs()
        writeWhole(keyFile, sealed)
        return fresh
    }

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
        /** How long the screen lock, once entered, lets the keystore's key work. */
        const val AUTH_SECONDS = 300
        const val PICTURE = ".pic"
        const val INFO = ".info"
        const val THUMBNAIL_PX = 360
        const val PREFS = "private"
    }
}
