package com.personal.omnicompanion.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted storage for the relay WebSocket credentials (URL + bearer token).
 *
 * Implements the "EncryptedSharedPreferences" behaviour from the v3.1 spec
 * without pulling the deprecated androidx.security library: values are sealed
 * with an AES-256-GCM key that lives in the Android Keystore and never leaves
 * secure hardware / TEE.
 */
object CryptoPrefs {

    private const val PREFS = "omni_secure_prefs"
    private const val KEY_ALIAS = "omni_relay_master_key"
    private const val IV_B64 = "iv"
    private const val CT_B64 = "ct"

    private const val FIELD_RELAY_URL = "relay_url"
    private const val FIELD_RELAY_TOKEN = "relay_token"

    // v4.0 triple-tier failover transport configuration.
    private const val FIELD_DISCOVERY_URL = "discovery_url"
    private const val FIELD_STATIC_URL = "static_domain_url"
    private const val FIELD_MESH_URL = "mesh_lan_url"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ //
    // Relay configuration
    // ------------------------------------------------------------------ //

    fun relayUrl(ctx: Context): String = decrypt(ctx, FIELD_RELAY_URL) ?: ""

    fun relayToken(ctx: Context): String = decrypt(ctx, FIELD_RELAY_TOKEN) ?: ""

    fun saveRelay(ctx: Context, url: String, token: String) {
        encrypt(ctx, FIELD_RELAY_URL, url.trim())
        encrypt(ctx, FIELD_RELAY_TOKEN, token.trim())
        AppLogEngine.info("SEC", "Relay credentials saved (encrypted, Keystore AES-256-GCM)")
    }

    fun isConfigured(ctx: Context): Boolean =
        relayUrl(ctx).isNotBlank() && relayToken(ctx).isNotBlank()

    // ------------------------------------------------------------------ //
    // v4.0 triple-tier failover configuration
    // ------------------------------------------------------------------ //

    /** Tier 1 — Dynamic Discovery endpoint (Gist / Worker / KV / Firebase). */
    fun discoveryUrl(ctx: Context): String = decrypt(ctx, FIELD_DISCOVERY_URL) ?: ""

    /** Tier 2 — Static Ngrok / Cloudflare dedicated tunnel hostname. */
    fun staticDomainUrl(ctx: Context): String = decrypt(ctx, FIELD_STATIC_URL) ?: ""

    /** Tier 3 — Tailscale / WireGuard mesh IP or LAN fallback. */
    fun meshLanUrl(ctx: Context): String = decrypt(ctx, FIELD_MESH_URL) ?: ""

    /**
     * Persists the complete triple-tier stack. The bearer token is shared by
     * every tier; Tier 1 may override it per-poll via the discovery payload's
     * "auth_token" field.
     */
    fun saveTiers(
        ctx: Context,
        discovery: String,
        staticDomain: String,
        mesh: String,
        token: String
    ) {
        encrypt(ctx, FIELD_DISCOVERY_URL, normalizeDiscoveryUrl(discovery))
        encrypt(ctx, FIELD_STATIC_URL, normalizeUrl(staticDomain))
        encrypt(ctx, FIELD_MESH_URL, normalizeUrl(mesh))
        encrypt(ctx, FIELD_RELAY_TOKEN, token.trim())
        // Keep the legacy single-relay field in sync with the static tier so
        // the LAN status endpoints and older tooling keep working.
        encrypt(ctx, FIELD_RELAY_URL, normalizeUrl(staticDomain.ifBlank { mesh }))
        AppLogEngine.info("SEC", "Triple-tier transport config saved (Keystore AES-256-GCM)")
    }

    /** True when at least one tier (or legacy relay) is configured. */
    fun isAnyTierConfigured(ctx: Context): Boolean =
        discoveryUrl(ctx).isNotBlank() ||
                staticDomainUrl(ctx).isNotBlank() ||
                meshLanUrl(ctx).isNotBlank() ||
                isConfigured(ctx)

    /**
     * Normalises a discovery endpoint: it is a plain HTTP(S) URL (REST KV /
     * gist / worker), NOT a WebSocket — ws:// input is downgraded to http(s).
     */
    fun normalizeDiscoveryUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        if (url.startsWith("ws://")) url = "http" + url.removePrefix("ws")
        if (url.startsWith("wss://")) url = "https" + url.removePrefix("wss")
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        return url
    }

    /** Normalises a user-typed relay URL into ws:// or wss:// form. */
    fun normalizeUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
            url = if (url.startsWith("http://")) "ws" + url.removePrefix("http")
            else if (url.startsWith("https://")) "wss" + url.removePrefix("https")
            else "wss://$url"
        }
        return url
    }

    /** Short human label for the configured relay (host:port). */
    fun relayHost(raw: String): String = try {
        val noScheme = raw.removePrefix("wss://").removePrefix("ws://")
        noScheme.substringBefore('/').ifBlank { raw }
    } catch (_: Throwable) {
        raw
    }

    // ------------------------------------------------------------------ //
    // Keystore AES-256-GCM sealing
    // ------------------------------------------------------------------ //

    private fun masterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(ctx: Context, field: String, plain: String) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, masterKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            prefs(ctx).edit()
                .putString("$field.$IV_B64", Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString("$field.$CT_B64", Base64.encodeToString(ct, Base64.NO_WRAP))
                .apply()
        } catch (t: Throwable) {
            // Keystore unavailable (rare ROM bug) — fall back to plaintext
            // rather than losing the user's relay configuration entirely.
            AppLogEngine.warn("SEC", "Keystore encryption failed (${t.javaClass.simpleName}) — storing field unprotected")
            prefs(ctx).edit().putString("$field.plain", plain).apply()
        }
    }

    private fun decrypt(ctx: Context, field: String): String? {
        val p = prefs(ctx)
        // Fallback path first (only present if Keystore sealing failed).
        p.getString("$field.plain", null)?.let { return it }
        val ivB64 = p.getString("$field.$IV_B64", null) ?: return null
        val ctB64 = p.getString("$field.$CT_B64", null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                masterKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (t: Throwable) {
            AppLogEngine.warn("SEC", "Decrypt failed for $field (${t.javaClass.simpleName})")
            null
        }
    }
}
