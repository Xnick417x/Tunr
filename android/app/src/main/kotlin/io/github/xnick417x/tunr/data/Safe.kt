package io.github.xnick417x.tunr.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Encrypts the sign-in with a key that never leaves this phone's own keystore.
object Safe {
    private const val NAME = "tunr.sign-in"
    private const val IV = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        val made = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        made.init(
            KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return made.generateKey()
    }

    // A key that can't be used any more is replaced, or signing in would fail forever.
    fun seal(plain: ByteArray) = twice { lock(plain) } ?: twice {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(NAME)
        lock(plain)
    }

    private fun lock(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plain)
    }

    fun unseal(sealed: ByteArray) = twice {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV))
        c.doFinal(sealed, IV, sealed.size - IV)
    }

    // The keystore is its own service and sometimes misses the first call after a start.
    @Synchronized
    private fun twice(run: () -> ByteArray): ByteArray? {
        repeat(2) { n ->
            try {
                return run()
            } catch (e: Exception) {
                Log.w("Tunr", "the keystore failed", e)
                if (n == 0) Thread.sleep(150)
            }
        }
        return null
    }
}
