package dev.heeler.android.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The 32-byte `secretKey` Swift seals passwords and the device key with
 * (BRIDGE.md, "Start"). It lives in an app-private file, itself sealed with
 * AES-GCM by a key that never leaves the Android Keystore.
 */
object SecretKeyFile {
    private const val ALIAS = "dev.heeler.android.secretKey"
    private const val TAG_BITS = 128

    /** The key as base64, made on first use and the same on every later start. */
    fun load(filesDir: File): String {
        val file = File(filesDir, "secret-key.sealed")
        val wrapping = keystoreKey()
        if (file.exists()) {
            val sealed = file.readBytes()
            val iv = sealed.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapping, GCMParameterSpec(TAG_BITS, iv))
            val key = cipher.doFinal(sealed, 12, sealed.size - 12)
            return Base64.encodeToString(key, Base64.NO_WRAP)
        }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapping)
        val sealed = cipher.iv + cipher.doFinal(key)
        val temporary = File(filesDir, "secret-key.sealed.tmp")
        temporary.writeBytes(sealed)
        check(temporary.renameTo(file)) { "could not save the sealed secret key" }
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
