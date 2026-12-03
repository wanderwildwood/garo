package com.wanderwildwood.garo.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom

class SealedTest {
    private val key = ByteArray(32) { it.toByte() }
    private val id = "0123456789abcdef0123456789abcdef"
    // The first bytes of a JPEG, and then some.
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(5000) { (it * 7).toByte() }

    private fun throws(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            return
        }
        fail("expected a refusal")
    }

    @Test fun sealsAndOpensBackTheSameBytes() {
        val file = Sealed.seal(key, Sealed.PICTURE, id, jpeg)
        assertArrayEquals(jpeg, Sealed.open(key, Sealed.PICTURE, id, file))
        assertEquals(Sealed.HEADER + jpeg.size + 16, file.size)
    }

    @Test fun theFileIsNotTheJpeg() {
        val file = Sealed.seal(key, Sealed.PICTURE, id, jpeg)
        // Starts with this app's own mark, not a JPEG's, and the picture's bytes are nowhere in it as they were.
        assertArrayEquals("GARO".toByteArray(), file.copyOfRange(0, 4))
        assertFalse(file.copyOfRange(Sealed.HEADER, Sealed.HEADER + 64).contentEquals(jpeg.copyOfRange(0, 64)))
    }

    @Test fun eachSealingHasItsOwnNonce() {
        val a = Sealed.unframe(Sealed.seal(key, Sealed.PICTURE, id, jpeg))
        val b = Sealed.unframe(Sealed.seal(key, Sealed.PICTURE, id, jpeg))
        assertFalse(a.nonce.contentEquals(b.nonce))
        assertFalse(a.body.contentEquals(b.body))
    }

    @Test fun refusesTheWrongKeyIdKindOrAnyChangedByte() {
        val file = Sealed.seal(key, Sealed.PICTURE, id, jpeg)
        throws { Sealed.open(ByteArray(32), Sealed.PICTURE, id, file) }
        throws { Sealed.open(key, Sealed.PICTURE, "f".repeat(32), file) }
        throws { Sealed.open(key, Sealed.INFO, id, file) }
        for (at in listOf(0, 4, 5, 6, Sealed.HEADER, file.size / 2, file.size - 1)) {
            val bent = file.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            throws { Sealed.open(key, Sealed.PICTURE, id, bent) }
        }
        throws { Sealed.open(key, Sealed.PICTURE, id, file.copyOf(10)) }
    }

    @Test fun framesAndUnframes() {
        val nonce = ByteArray(Sealed.NONCE) { 9 }
        val body = ByteArray(40) { 3 }
        val f = Sealed.unframe(Sealed.frame(Sealed.KEY, nonce, body))
        assertEquals(Sealed.KEY, f.kind)
        assertArrayEquals(nonce, f.nonce)
        assertArrayEquals(body, f.body)
    }

    @Test fun detailsRoundTrip() {
        val meta = Sealed.Meta(
            name = "IMG_20261203_101500.jpg",
            mime = "image/jpeg",
            taken = 1_796_000_000_000L,
            modified = 1_796_000_100_000L,
            width = 4000,
            height = 3000,
            size = 2_345_678L,
            path = "DCIM/Camera/",
            thumbnail = byteArrayOf(1, 2, 3),
        )
        assertEquals(meta, Sealed.Meta.decode(meta.encode()))
        val bare = Sealed.Meta("a.png", null, null, 0L, 0, 0, 0L, null)
        assertEquals(bare, Sealed.Meta.decode(bare.encode()))
        val sealed = Sealed.seal(key, Sealed.INFO, id, meta.encode())
        assertEquals(meta, Sealed.Meta.decode(Sealed.open(key, Sealed.INFO, id, sealed)))
    }

    @Test fun namesAreRandomHexAndNothingElseIsAccepted() {
        val random = SecureRandom()
        val a = Sealed.newId(random)
        val b = Sealed.newId(random)
        assertTrue(Sealed.isId(a))
        assertNotEquals(a, b)
        assertFalse(Sealed.isId("../" + a.drop(3)))
        assertFalse(Sealed.isId(a.uppercase()))
        assertFalse(Sealed.isId(a + "0"))
        assertFalse(Sealed.isId("album.key"))
        assertTrue(Sealed.number(a) >= 0)
        assertEquals(Sealed.number(a), Sealed.number(a))
    }

    @Test fun movesBackWhereAndroidAllows() {
        assertEquals("DCIM/Camera/", Sealed.restoreTo("DCIM/Camera/"))
        assertEquals("DCIM/Camera/", Sealed.restoreTo("DCIM/Camera"))
        assertEquals("Pictures/Screenshots/", Sealed.restoreTo("Pictures/Screenshots/"))
        assertEquals("Pictures/", Sealed.restoreTo(null))
        assertEquals("Pictures/", Sealed.restoreTo(""))
        assertEquals("Pictures/", Sealed.restoreTo("Download/"))
        assertEquals("Pictures/", Sealed.restoreTo("DCIM/../Android/data/"))
        assertEquals("Pictures/", Sealed.restoreTo("DCIMx/"))
    }
}
