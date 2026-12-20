package com.kaixu.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.kaixu.android.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.*

internal const val OFFLINE_WINDOW = 7L * 24 * 60 * 60 * 1000

internal interface SessionVault {
    fun read(): JsonObject?
    fun write(value: JsonObject)
    fun clear()
}

/** Keystore 密钥不可导出。绑定 API 地址，避免切换服务器后将令牌发往其他环境。 */
internal class AndroidSessionVault(context: Context) : SessionVault {
    private val prefs = context.getSharedPreferences("account_session", Context.MODE_PRIVATE)
    private val alias = "kaixu.session.v1"

    private fun cipher(mode: Int, iv: ByteArray? = null): Cipher {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keys.getKey(alias, null) as? SecretKey ?: run {
            check(mode == Cipher.ENCRYPT_MODE)
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (iv == null) init(mode, key) else init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(BuildConfig.API_ROOT.encodeToByteArray())
        }
    }

    override fun read(): JsonObject? {
        val bytes = Base64.decode(prefs.getString("session", null) ?: return null, Base64.NO_WRAP)
        val cipher = cipher(Cipher.DECRYPT_MODE, bytes.copyOfRange(0, 12))
        return Json.parseToJsonElement(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()).jsonObject
    }

    override fun write(value: JsonObject) {
        val cipher = cipher(Cipher.ENCRYPT_MODE)
        val bytes = cipher.iv + cipher.doFinal(value.toString().encodeToByteArray())
        check(prefs.edit().putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
    }

    override fun clear() {
        if (!prefs.edit().clear().commit()) {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }
}
