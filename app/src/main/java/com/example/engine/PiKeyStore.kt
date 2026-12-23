package com.example.engine

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Almacén seguro de credenciales API (BYOK) usando Android Keystore (AES-256-GCM).
 * Las claves nunca se hardcodean, nunca se incluyen en el APK ni se escriben en logs.
 */
class PiKeyStore(context: Context) {

    private val prefs = context.getSharedPreferences("pi_provider_secrets", Context.MODE_PRIVATE)
    private val alias = "pi_terminal_byok_aes_key"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun saveApiKey(providerKey: String, apiKey: String) {
        val cleaned = apiKey.trim()
        if (cleaned.isEmpty()) {
            prefs.edit().remove("key_$providerKey").apply()
            return
        }
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            val b64 = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString("key_$providerKey", b64).apply()
        }
    }

    fun loadApiKey(providerKey: String): String {
        val b64 = prefs.getString("key_$providerKey", null) ?: return ""
        return runCatching {
            val combined = Base64.decode(b64, Base64.NO_WRAP)
            val ivLen = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun hasKey(providerKey: String): Boolean = loadApiKey(providerKey).isNotBlank()

    fun deleteApiKey(providerKey: String) {
        prefs.edit().remove("key_$providerKey").apply()
    }

    fun saveProviderConfig(config: PiProviderConfig) {
        prefs.edit()
            .putString("active_provider", config.provider.key)
            .putString("model_${config.provider.key}", config.model.trim())
            .putString("base_url_${config.provider.key}", config.baseUrl.trim())
            .putBoolean("agent_use_rootfs", config.executeShellInRootfs)
            .putString("system_prompt", config.customSystemPrompt)
            .putString("thinking_level", config.thinkingLevel)
            .apply()
    }

    fun loadProviderConfig(): PiProviderConfig {
        val savedKey = prefs.getString("active_provider", PiProvider.ANTHROPIC.key)
        val provider = PiProvider.fromKey(savedKey)
        val model = prefs.getString("model_${provider.key}", null)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultModel
        val baseUrl = prefs.getString("base_url_${provider.key}", null)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
        val useRootfs = prefs.getBoolean("agent_use_rootfs", true)
        val systemPrompt = prefs.getString("system_prompt", "") ?: ""
        val thinkingLevel = prefs.getString("thinking_level", "off") ?: "off"
        return PiProviderConfig(
            provider = provider,
            model = model,
            baseUrl = baseUrl,
            executeShellInRootfs = useRootfs,
            customSystemPrompt = systemPrompt,
            thinkingLevel = thinkingLevel
        )
    }
}
