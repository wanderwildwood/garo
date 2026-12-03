package com.wanderwildwood.garo.media

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * How a private picture is kept on disk: plain Java, no Android, so it can be tested as it is.
 *
 * Every file starts the same way: "GARO", a format number, what kind of file it is, and the
 * nonce it was sealed with; AES-256-GCM after that, the tag at the end. The start of the file
 * and the picture's id are sealed in alongside, so a file renamed onto another picture's name,
 * or a picture's details swapped for another's, fails to open rather than showing the wrong one.
 */
object Sealed {
    /** The picture itself, byte for byte as it left the phone's storage. */
    const val PICTURE: Byte = 'P'.code.toByte()
    /** Its details and a small picture for the grid. */
    const val INFO: Byte = 'I'.code.toByte()
    /** The album's own key, sealed by the phone's keystore. */
    const val KEY: Byte = 'K'.code.toByte()

    private val MAGIC = byteArrayOf('G'.code.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'O'.code.toByte())
    private const val VERSION: Byte = 1
    const val NONCE = 12
    const val TAG_BITS = 128
    const val HEADER = 4 + 1 + 1 + NONCE

    /** The bytes every file of [kind] starts with, before its nonce. */
    fun lead(kind: Byte): ByteArray = MAGIC + VERSION + kind

    /** What is sealed in beside the contents: the file's lead and the picture it belongs to. */
    fun aad(kind: Byte, id: String): ByteArray = lead(kind) + id.toByteArray(Charsets.UTF_8)

    /** A whole file: the lead, the nonce, then what the cipher gave back. */
    fun frame(kind: Byte, nonce: ByteArray, body: ByteArray): ByteArray {
        require(nonce.size == NONCE) { "nonce" }
        return lead(kind) + nonce + body
    }

    /** A file taken apart again. Anything that does not start as this app writes is refused. */
    class Framed(val kind: Byte, val nonce: ByteArray, val body: ByteArray)

    fun unframe(file: ByteArray): Framed {
        require(file.size >= HEADER + TAG_BITS / 8) { "too short" }
        require(file.copyOfRange(0, 4).contentEquals(MAGIC)) { "not a private picture" }
        require(file[4] == VERSION) { "a newer format" }
        return Framed(file[5], file.copyOfRange(6, HEADER), file.copyOfRange(HEADER, file.size))
    }

    /** Seals [plain] with the album's [key]; a fresh nonce each time. */
    fun seal(key: ByteArray, kind: Byte, id: String, plain: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad(kind, id))
        return frame(kind, nonce, cipher.doFinal(plain))
    }

    /** Opens what [seal] made. Throws if the key, the id or a single byte is wrong. */
    fun open(key: ByteArray, kind: Byte, id: String, file: ByteArray): ByteArray {
        val f = unframe(file)
        require(f.kind == kind) { "another kind of file" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, f.nonce))
        cipher.updateAAD(aad(kind, id))
        return cipher.doFinal(f.body)
    }

    /** A new picture's name on disk: 32 random hex digits, nothing of the original's. */
    fun newId(random: SecureRandom = SecureRandom()): String =
        ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private val ID = Regex("[0-9a-f]{32}")

    /** Only names this app made are opened or deleted: never "..", a slash, or anything else. */
    fun isId(s: String): Boolean = ID.matches(s)

    /** A number for the screens, which tell pictures apart by one; the same id always gives the same. */
    fun number(id: String): Long = id.take(15).toLong(16)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    /**
     * Where a picture goes when it is moved back: the folder it came from, when Android lets a
     * picture be put there (under DCIM or Pictures), and otherwise Pictures.
     */
    fun restoreTo(path: String?): String {
        val p = path?.trim()?.trimStart('/').orEmpty()
        val safe = p.isNotEmpty() && p.split('/').none { it == ".." || it == "." } &&
            (p == "DCIM" || p.startsWith("DCIM/") || p == "Pictures" || p.startsWith("Pictures/"))
        if (!safe) return "Pictures/"
        return if (p.endsWith("/")) p else "$p/"
    }

    /** What is kept about a private picture besides the picture: enough to show it and put it back. */
    data class Meta(
        val name: String,
        val mime: String?,
        val taken: Long?,
        val modified: Long,
        val width: Int,
        val height: Int,
        val size: Long,
        /** The folder it came from, e.g. "DCIM/Camera/". */
        val path: String?,
        /** A small JPEG for the grid; empty when none could be made. */
        val thumbnail: ByteArray = ByteArray(0),
    ) {
        fun encode(): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { d ->
                d.writeInt(1)
                d.writeUTF(name)
                d.writeUTF(mime.orEmpty())
                d.writeLong(taken ?: -1L)
                d.writeLong(modified)
                d.writeInt(width)
                d.writeInt(height)
                d.writeLong(size)
                d.writeUTF(path.orEmpty())
                d.writeInt(thumbnail.size)
                d.write(thumbnail)
            }
            return out.toByteArray()
        }

        // Only the fields compare: the thumbnail is a byte array, compared by content.
        override fun equals(other: Any?): Boolean = other is Meta && name == other.name && mime == other.mime &&
            taken == other.taken && modified == other.modified && width == other.width && height == other.height &&
            size == other.size && path == other.path && thumbnail.contentEquals(other.thumbnail)

        override fun hashCode(): Int = listOf(name, mime, taken, modified, width, height, size, path).hashCode() * 31 +
            thumbnail.contentHashCode()

        companion object {
            fun decode(bytes: ByteArray): Meta = DataInputStream(ByteArrayInputStream(bytes)).use { d ->
                require(d.readInt() == 1) { "a newer format" }
                Meta(
                    name = d.readUTF(),
                    mime = d.readUTF().ifEmpty { null },
                    taken = d.readLong().takeIf { it >= 0 },
                    modified = d.readLong(),
                    width = d.readInt(),
                    height = d.readInt(),
                    size = d.readLong(),
                    path = d.readUTF().ifEmpty { null },
                    thumbnail = ByteArray(d.readInt().also { require(it in 0..MAX_THUMBNAIL) }).also(d::readFully),
                )
            }

            private const val MAX_THUMBNAIL = 4 * 1024 * 1024
        }
    }
}
