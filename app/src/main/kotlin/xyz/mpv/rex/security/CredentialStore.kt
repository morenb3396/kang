package xyz.mpv.rex.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores SMB passwords encrypted by a non-exportable Android Keystore key. */
class CredentialStore(context: Context) {
  private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun put(serverId: Long, password: CharArray) {
    if (serverId <= 0) return
    if (password.isEmpty()) {
      remove(serverId)
      return
    }
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key())
    val encrypted = cipher.doFinal(String(password).toByteArray(Charsets.UTF_8))
    val payload = cipher.iv + encrypted
    preferences.edit().putString(serverId.toString(), Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    password.fill('\u0000')
  }

  fun get(serverId: Long): String {
    val encoded = preferences.getString(serverId.toString(), null) ?: return ""
    return runCatching {
      val payload = Base64.decode(encoded, Base64.NO_WRAP)
      val iv = payload.copyOfRange(0, IV_BYTES)
      val encrypted = payload.copyOfRange(IV_BYTES, payload.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
      cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }.getOrDefault("")
  }

  fun remove(serverId: Long) {
    preferences.edit().remove(serverId.toString()).apply()
  }

  private fun key(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
      init(
        KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setRandomizedEncryptionRequired(true)
          .build(),
      )
      generateKey()
    }
  }

  private companion object {
    const val PREFS_NAME = "kang_credentials"
    const val KEY_ALIAS = "kang_smb_credentials_v1"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
    const val TAG_BITS = 128
  }
}
