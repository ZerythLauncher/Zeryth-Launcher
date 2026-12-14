package android.zeryth.launcher.game.account

import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Reader for the Rust engine's own account store (filesDir/accounts/).
 *
 * The engine (Starling/Sunrise) keeps switchable Microsoft/Ely profiles there:
 * `accounts.json` (names/UUIDs only) plus one sealed secret per account
 * (`<key>.sealed`, key = uuid for Microsoft, `ely<uuid>` for Ely). The sealed
 * payload is the store's `Secrets` JSON — {refresh_token, minecraft_token,
 * minecraft_expires_at (epoch seconds), xuid?} — encrypted with the Android
 * Keystore key `starling-account` (AES-256-GCM, format
 * `[ivLength:1][iv][ciphertext+tag]`, see the engine shell's
 * `StarlingActivity.sealSecret`/`openSecret`). Same UID, same keystore: the
 * launcher can decrypt exactly what the engine sealed.
 *
 * For Ely.by, `refresh_token` holds the authlib **client token** (renewal is
 * `POST {base}/auth/refresh {accessToken, clientToken, selectedProfile}`),
 * matching what Zeryth's auth-server accounts keep in `clientToken`.
 *
 * Everything here is best-effort: any format drift yields an empty/partial
 * result instead of an error, and token material is never logged.
 */
internal object AccountFederation {

    data class EngineAccount(
        /** "microsoft" or "ely" */
        val provider: String,
        /** Profile UUID without dashes, lowercase. */
        val uuid: String,
        val name: String,
        val refreshToken: String,
        val accessToken: String,
        val expiresAtMs: Long,
        val xuid: String?
    )

    fun readEngineAccounts(accountsDir: File): List<EngineAccount> {
        val index = File(accountsDir, "accounts.json")
        if (!index.isFile) return emptyList()
        val root = runCatching { JSONObject(index.readText()) }.getOrNull() ?: return emptyList()
        val accounts = root.optJSONArray("accounts") ?: return emptyList()
        val result = mutableListOf<EngineAccount>()
        for (i in 0 until accounts.length()) {
            val entry = accounts.optJSONObject(i) ?: continue
            val provider = entry.optString("provider", "microsoft").lowercase()
            if (provider != "microsoft" && provider != "ely") continue
            val uuid = entry.optString("uuid").replace("-", "").lowercase()
            val name = entry.optString("name")
            if (uuid.length != 32 || name.isBlank()) continue
            val key = if (provider == "ely") "ely$uuid" else uuid
            // Sunrise keeps sealed secrets in accounts/secrets/; older
            // Horizon builds kept them directly in accounts/. Try both.
            val sealedFile = File(accountsDir, "secrets/$key.sealed")
                .takeIf { it.isFile } ?: File(accountsDir, "$key.sealed")
            val secretJson = openSecret(sealedFile) ?: continue
            val secret = runCatching { JSONObject(secretJson) }.getOrNull() ?: continue
            val accessToken = secret.optString("minecraft_token")
            val refreshToken = secret.optString("refresh_token")
            if (accessToken.isBlank() || refreshToken.isBlank()) continue
            result += EngineAccount(
                provider = provider,
                uuid = uuid,
                name = name,
                refreshToken = refreshToken,
                accessToken = accessToken,
                expiresAtMs = secret.optLong("minecraft_expires_at", 0L) * 1000L,
                xuid = secret.optString("xuid").takeIf { it.isNotBlank() }
            )
        }
        return result
    }

    fun dashedUuid(undashed: String): String =
        if (undashed.length == 32) {
            "${undashed.substring(0, 8)}-${undashed.substring(8, 12)}-" +
                "${undashed.substring(12, 16)}-${undashed.substring(16, 20)}-" +
                undashed.substring(20)
        } else {
            undashed
        }

    private fun openSecret(file: File): String? {
        val sealed = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: return null
        return runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            // Only an existing key decrypts an existing seal; never mint a new
            // key here (it would silently replace the engine's if recreated).
            val key = keyStore.getKey(SECRET_KEY_ALIAS, null) as? SecretKey ?: return null
            val ivLength = sealed[0].toInt() and 0xFF
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 1, ivLength))
            String(cipher.doFinal(sealed, 1 + ivLength, sealed.size - 1 - ivLength), Charsets.UTF_8)
        }.getOrNull()
    }

    private const val SECRET_KEY_ALIAS = "starling-account"
}
