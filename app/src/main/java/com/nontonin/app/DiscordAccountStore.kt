package com.nontonin.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class DiscordAccount(
    val id: String,
    val username: String,
    val displayName: String,
    val token: String,
    val enabled: Boolean = true
)

/**
 * Stores multiple Discord accounts locally with AES-GCM encryption backed by Android Keystore.
 * Tokens are never logged or sent anywhere except directly to Discord API / Gateway.
 */
object DiscordAccountStore {
    private const val PREFS = "discord_rpc_prefs"
    private const val KEY_ENABLED = "discord_rpc_enabled"
    private const val KEY_ACCOUNTS = "discord_rpc_accounts"
    private const val KEY_APP_ID = "discord_rpc_app_id"
    const val DEFAULT_APPLICATION_ID = "962990036020756480"
    private const val KEYSTORE_ALIAS = "mirunema_discord_rpc_key"
    private const val MAX_ACCOUNTS = 5

    fun sanitizeToken(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw
            .replace("\r", "")
            .replace("\n", "")
            .replace("\t", "")
            .trim()
        repeat(4) {
            val prev = s
            s = s.trim()
            s = when {
                s.startsWith("\\\"") && s.endsWith("\\\"") && s.length >= 4 -> s.substring(2, s.length - 2)
                s.startsWith("\"") && s.endsWith("\"") && s.length >= 2 -> s.substring(1, s.length - 1)
                s.startsWith("'") && s.endsWith("'") && s.length >= 2 -> s.substring(1, s.length - 1)
                else -> s
            }.trim()
            s = s.replace(Regex("""^(?:Bearer|Bot)\s+""", RegexOption.IGNORE_CASE), "").trim()
            if (s == prev) return@repeat
        }
        return s.replace(Regex("""\s+"""), "")
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getApplicationId(context: Context): String {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_APP_ID, null)?.trim().orEmpty()
        return raw.ifBlank { DEFAULT_APPLICATION_ID }
    }

    fun setApplicationId(context: Context, appId: String?) {
        val clean = appId?.trim().orEmpty()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_APP_ID, clean).apply()
    }

    @Synchronized
    fun listAccounts(context: Context): List<DiscordAccount> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<DiscordAccount>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val enc = o.optString("tok")
                if (id.isBlank() || enc.isBlank()) continue
                val token = decrypt(enc)
                if (token.isBlank()) continue
                out.add(
                    DiscordAccount(
                        id = id,
                        username = o.optString("u", "discord"),
                        displayName = o.optString("dn", o.optString("u", "Discord")),
                        token = token,
                        enabled = o.optBoolean("en", true)
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun listEnabledAccounts(context: Context): List<DiscordAccount> {
        if (!isEnabled(context)) return emptyList()
        return listAccounts(context).filter { it.enabled }.take(4)
    }

    @Synchronized
    fun addOrUpdate(context: Context, username: String, displayName: String, rawToken: String): DiscordAccount? {
        val token = sanitizeToken(rawToken)
        if (token.length < 20) return null
        val cur = listAccounts(context).toMutableList()
        val cleanUser = username.trim().removePrefix("@").ifBlank { "discord_user" }
        val cleanDisplay = displayName.trim().ifBlank { cleanUser }
        val existingIdx = cur.indexOfFirst { it.token == token || it.username.equals(cleanUser, ignoreCase = true) }
        val account = if (existingIdx >= 0) {
            val updated = cur[existingIdx].copy(
                username = cleanUser,
                displayName = cleanDisplay,
                token = token,
                enabled = true
            )
            cur[existingIdx] = updated
            updated
        } else {
            val created = DiscordAccount(
                id = UUID.randomUUID().toString(),
                username = cleanUser,
                displayName = cleanDisplay,
                token = token,
                enabled = true
            )
            if (cur.size >= MAX_ACCOUNTS) cur.removeAt(0)
            cur.add(created)
            created
        }
        persist(context, cur)
        return account
    }

    @Synchronized
    fun toggleAccount(context: Context, id: String, enabled: Boolean) {
        val updated = listAccounts(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
        persist(context, updated)
    }

    @Synchronized
    fun removeAccount(context: Context, id: String) {
        val updated = listAccounts(context).filterNot { it.id == id }
        persist(context, updated)
    }

    private fun persist(context: Context, list: List<DiscordAccount>) {
        val arr = JSONArray()
        for (a in list) {
            val o = JSONObject()
                .put("id", a.id)
                .put("u", a.username)
                .put("dn", a.displayName)
                .put("tok", encrypt(a.token))
                .put("en", a.enabled)
            arr.put(o)
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(KEYSTORE_ALIAS, null)?.let { return it as SecretKey }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun encrypt(plain: String): String {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            "enc:" + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Throwable) {
            // Fallback only for non-Keystore JVM unit tests
            "raw:" + Base64.encodeToString(plain.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    private fun decrypt(encoded: String): String {
        return try {
            when {
                encoded.startsWith("enc:") -> {
                    val combined = Base64.decode(encoded.removePrefix("enc:"), Base64.NO_WRAP)
                    val iv = combined.copyOfRange(0, 12)
                    val ct = combined.copyOfRange(12, combined.size)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
                    String(cipher.doFinal(ct), Charsets.UTF_8)
                }
                encoded.startsWith("raw:") -> {
                    String(Base64.decode(encoded.removePrefix("raw:"), Base64.NO_WRAP), Charsets.UTF_8)
                }
                else -> ""
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
