package com.isaac.ridelab.data.repository

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.isaac.ridelab.cyclingclaw.CyclingClawAccount
import com.isaac.ridelab.cyclingclaw.CyclingClawEndpointPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object CyclingClawAccountCodec {
    fun encode(account: CyclingClawAccount): String = JSONObject()
        .put("version", 1)
        .put("serverUrl", account.serverUrl)
        .put("username", account.username)
        .put("token", account.token)
        .put("allowLocalHttp", account.allowLocalHttp)
        .toString()

    fun decode(text: String): CyclingClawAccount {
        val json = JSONObject(text)
        check(json.getInt("version") == 1)
        return CyclingClawAccount(
            serverUrl = json.optString("serverUrl").ifBlank { CyclingClawEndpointPolicy.DEFAULT_SERVER },
            username = json.optString("username"),
            token = json.optString("token"),
            allowLocalHttp = json.optBoolean("allowLocalHttp", false)
        )
    }
}

/**
 * Encrypted, no-backup storage for the CyclingClaw server URL, username and
 * bearer token. Passwords are never stored. Same AndroidKeyStore pattern as
 * the former AI settings store.
 */
class CyclingClawAccountStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "cyclingclaw-account.bin"))

    suspend fun read(): CyclingClawAccount = withContext(Dispatchers.IO) {
        if (!file.baseFile.exists()) return@withContext CyclingClawAccount()
        check(file.baseFile.length() <= 131_072)
        val bytes = file.readFully()
        check(bytes.size >= 29 && bytes[0] == 1.toByte())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
        cipher.updateAAD(AAD)
        val plain = cipher.doFinal(bytes.copyOfRange(13, bytes.size))
        CyclingClawAccountCodec.decode(plain.toString(Charsets.UTF_8))
    }

    suspend fun save(account: CyclingClawAccount) = withContext(Dispatchers.IO) {
        val plain = CyclingClawAccountCodec.encode(account).toByteArray(Charsets.UTF_8)
        check(plain.size <= 120_000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(AAD)
        val encrypted = byteArrayOf(1) + cipher.iv + cipher.doFinal(plain)
        val stream = file.startWrite()
        try {
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "ridelab_cyclingclaw_account_v1"
        val AAD = "RideLab.cyclingclaw.account.v1".toByteArray(Charsets.UTF_8)
    }
}
