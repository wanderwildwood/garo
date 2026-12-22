package com.wanderwildwood.garo.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import javax.crypto.Cipher

class FingerKeyTest {
    private val key = ByteArray(32) { it.toByte() }
    private val keyFile = ByteArray(78) { (it * 3).toByte() }

    @Test fun theCopyGivesBackTheAlbumsKey() {
        assertArrayEquals(key, FingerKey.key(FingerKey.payload(key, keyFile), keyFile))
    }

    @Test fun aCopyOfAnotherAlbumsKeyIsRefused() {
        val payload = FingerKey.payload(key, keyFile)
        val other = keyFile.copyOf().also { it[20] = (it[20] + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { FingerKey.key(payload, other) }
        assertThrows(IllegalArgumentException::class.java) { FingerKey.key(payload.copyOf(32), keyFile) }
        assertThrows(IllegalArgumentException::class.java) { FingerKey.key(payload + 0, keyFile) }
    }

    @Test fun sealedWithThePublicHalfAndOpenedWithThePrivate() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val payload = FingerKey.payload(key, keyFile)
        val sealed = FingerKey.seal(pair.public, payload)
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(Cipher.DECRYPT_MODE, pair.private, FingerKey.OAEP)
        assertArrayEquals(key, FingerKey.key(cipher.doFinal(sealed), keyFile))
    }
}
