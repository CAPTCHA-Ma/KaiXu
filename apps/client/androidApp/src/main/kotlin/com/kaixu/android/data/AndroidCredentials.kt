package com.kaixu.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.kaixu.android.BuildConfig
import com.kaixu.core.session.SessionCredentialStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val alias = "kaixu.session.v1"

private fun sessionKey(): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(alias, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        generateKey()
    }
}

internal fun androidCredentials(context: Context) = SessionCredentialStore(
    context.noBackupFilesDir.resolve("session.dat"), BuildConfig.API_ROOT,
    encrypt = { plain ->
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, sessionKey())
            check(iv.size == 12)
            iv + doFinal(plain)
        }
    },
    decrypt = { bytes ->
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, sessionKey(), GCMParameterSpec(128, bytes, 0, 12))
            doFinal(bytes, 12, bytes.size - 12)
        }
    },
)
