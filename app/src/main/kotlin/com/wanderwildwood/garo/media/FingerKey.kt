package com.wanderwildwood.garo.media

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * A second way to the private album's key, for a finger: a copy of it in [file], which only a
 * fingerprint the phone already knew when the copy was made can open.
 *
 * It is only ever a copy. The file sealed for the screen lock is the album's own and is never
 * touched from here, so whatever goes wrong with this one, the screen lock still opens the album.
 *
 * The copy is sealed with the public half of a pair whose private half stays in the phone's
 * keystore. That way it can be made quietly right after the screen lock was entered: sealing asks
 * for nothing, opening asks for a finger each time. A finger added to the phone makes Android
 * throw the private half away, so a new finger opens nothing until the screen lock has been
 * entered again and a new copy made.
 */
internal class FingerKey(private val context: Context, private val file: File) {

    /** A cipher waiting for a finger, and what it is to open. */
    class Ready(val cipher: Cipher, val sealed: ByteArray)

    /** Whether a finger is registered on a sensor Android rates as strong; no other can open a key. */
    private fun registered(): Boolean = context.getSystemService(BiometricManager::class.java)
        ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    /** Ready to ask for a finger, or null when only the screen lock will do: no finger, no copy, or a finger added since. */
    fun ready(): Ready? = runCatching {
        if (!file.exists() || !registered()) return null
        val opener = keyStore().getKey(ALIAS, null) as? PrivateKey ?: return null
        val cipher = Cipher.getInstance(TRANSFORM)
        // Refused here when a finger was added since: the key is gone for good.
        cipher.init(Cipher.DECRYPT_MODE, opener, OAEP)
        Ready(cipher, file.readBytes())
    }.getOrNull()

    /**
     * Makes the copy anew, with a new pair, and hands its bytes to [write]. The old copy goes
     * first, so a file never stands beside a pair it was not made with.
     */
    fun make(payload: ByteArray, write: (File, ByteArray) -> Unit) {
        forget()
        if (!registered()) return
        try {
            val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE).run {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                        .setKeySize(2048)
                        // SHA-1 is only for the padding's mask, the one the keystore uses there.
                        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                        .setUserAuthenticationRequired(true)
                        // 0: a finger for each use of the key, which is once an unlock.
                        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                        .setInvalidatedByBiometricEnrollment(true)
                        .build(),
                )
                generateKeyPair()
            }
            write(file, seal(pair.public, payload))
        } catch (e: Exception) {
            forget()
            throw e
        }
    }

    fun forget() {
        file.delete()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "garo-private-finger"
        private const val TRANSFORM = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
        private const val KEY_BYTES = 32

        /** Said outright on both sides: left alone, Java and the keystore do not agree on the mask. */
        internal val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

        /** Seals [payload] with the public half, taken out of the keystore's hands so that nothing is asked for. */
        internal fun seal(publicKey: PublicKey, payload: ByteArray): ByteArray {
            val plain = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey.encoded))
            return Cipher.getInstance(TRANSFORM).run {
                init(Cipher.ENCRYPT_MODE, plain, OAEP)
                doFinal(payload)
            }
        }

        /** What is sealed: the album's key, and which album.key file ([keyFile], its bytes) it is a copy of. */
        internal fun payload(key: ByteArray, keyFile: ByteArray): ByteArray {
            require(key.size == KEY_BYTES) { "key" }
            return key + Sealed.sha256(keyFile)
        }

        /**
         * The album's key out of an opened copy. Refused unless it was made from the same
         * album.key file as is there now: a picture must never be sealed with a key the screen
         * lock does not open too.
         */
        internal fun key(payload: ByteArray, keyFile: ByteArray): ByteArray {
            require(payload.size == KEY_BYTES * 2) { "not a copy of the key" }
            require(payload.copyOfRange(KEY_BYTES, payload.size).contentEquals(Sealed.sha256(keyFile))) { "a copy of another key" }
            return payload.copyOf(KEY_BYTES)
        }
    }
}
