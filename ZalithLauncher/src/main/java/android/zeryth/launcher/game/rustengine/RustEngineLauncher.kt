package android.zeryth.launcher.game.rustengine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.system.Os
import android.zeryth.launcher.game.account.Account
import android.zeryth.launcher.game.account.isLocalAccount
import android.zeryth.launcher.game.account.isMicrosoftAccount
import android.zeryth.launcher.coroutine.Task
import android.zeryth.launcher.game.account.wardrobe.skin.AccountSkinStore
import android.zeryth.launcher.game.account.wardrobe.skin.SkinModelType
import android.zeryth.launcher.game.account.wardrobe.skin.WardrobeModel
import android.zeryth.launcher.game.version.installed.VersionConfig
import android.zeryth.launcher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

private const val TAG = "RustEngineLauncher"

/** Android Keystore alias the engine shell seals account secrets with (StarlingActivity.secretKey). */
private const val SECRET_KEY_ALIAS = "starling-account"

/**
 * Bridges a Zeryth install to the Starling/Sunrise Rust engine activity.
 *
 * Engine contract (v0.8.0):
 * - The Java shell passes a game folder via `StarlingActivity.onStorage`;
 *   the engine uses it as cwd/HORIZON_HOME and game dir. We pass the
 *   version's own game dir (isolation/custom-path aware, mirroring
 *   `Version.getGameDir()`) through the `zeryth_rust_home` intent extra, so
 *   saves/resourcepacks/shaderpacks/screenshots/options.txt are shared
 *   with the Java engine instead of living in a Starling-only folder.
 *   `versions/`, `libraries/` and `assets/` are created as real folders
 *   in the game dir when it differs (symlinks cannot be created on
 *   shared storage; the v0.8.0 preparer downloads official files into
 *   the private dir and does not read this layout).
 * - Launch args come from `sunrise-args.txt` in the *private* dir
 *   (filesDir): one argv token per line (`--name` and its value are
 *   separate lines; a line like `--name Steve` is a single unknown
 *   token and the engine exits with a usage error), or `NAME=value`
 *   env lines.
 * - Account: `--session-file PATH` to a JSON
 *   {name, uuid, access_token, user_type: "msa"|"ely", xuid?} that must be
 *   owner-only (0600) and fresh; `--name` alone plays offline.
 * - Prepared resources live under the private dir (`--resources` default);
 *   the engine's own first-run flow prepares them from the vanilla layout
 *   at the game home (versions/<id>/<id>.{json,jar}, libraries/, assets/),
 *   which our installer already produces — we only stage the 26.3 links.
 */
object RustEngineLauncher {

    /** Intent extra carrying the game home; keep in sync with StarlingActivity. */
    const val EXTRA_HOME = "zeryth_rust_home"

    /** Intent extra carrying the version folder (for per-version control overrides). */
    const val EXTRA_VERSION_DIR = "zeryth_version_dir"

    private const val VULKAN_1_3_FEATURE = "android.hardware.vulkan.version"
    private const val VULKAN_1_3_VERSION = 0x400003

    fun supportsVulkan(context: Context): Boolean =
        context.packageManager.hasSystemFeature(VULKAN_1_3_FEATURE, VULKAN_1_3_VERSION)

    /**
     * Stage files and launch the engine activity.
     * @return null on success, otherwise a user-presentable error message.
     */
    suspend fun prepareAndLaunch(
        context: Context,
        gameHome: File,
        versionDir: File,
        versionName: String,
        vanillaId: String,
        account: Account?,
        task: Task? = null
    ): String? = withContext(Dispatchers.IO) {
        if (!RustEngineSupport.supports(RustEngineKind.STARLING, vanillaId)) {
            return@withContext "Rust Engine is not available for Minecraft $vanillaId"
        }
        // No hard Vulkan gate: the engine's Auto backend order tries Vulkan
        // first and falls back to OpenGL/GLES when no Vulkan adapter opens,
        // so launching is always attempted and fails gracefully in-engine.
        Logger.info(TAG, "Launching Rust engine (Vulkan 1.3 present: ${supportsVulkan(context)})")
        runCatching {
            val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull()
                ?: throw IllegalStateException("Cannot determine the device ABI for the Starling engine")
            val manifest = EnginePacks.fetchManifest(context)
            EnginePacks.ensureEnginePack(context, manifest, "starling", abi, task)
            val engineHome = resolveEngineHome(gameHome, versionDir)
            stageVanillaLayout(gameHome, engineHome, versionDir, versionName, vanillaId)

            val privateDir = context.filesDir
            // Native-mods folder the engine loads compiled libraries from.
            File(privateDir, "native-libs").mkdirs()
            // One argv token per line: "--name Steve" on a single line is
            // one unknown token to the engine, which then exits at once.
            val args = mutableListOf("--name", account?.username ?: "Steve")
            writeSessionFile(privateDir, account)?.let { session ->
                args += "--session-file"
                args += session.absolutePath
            }
            File(privateDir, "sunrise-args.txt").writeText(args.joinToString("\n") + "\n")
            // Per-instance native mod build: stage the engine's global choice
            // (files/native/current) from this version's config. The shell's
            // NativeMods.chosen still validates stamp/version/crash-count, so a
            // stale selection falls back to the embedded library on its own.
            val nativeModBuild = VersionConfig.parseConfig(versionDir).nativeModBuild
            if (nativeModBuild.isNotBlank()) {
                val nativeDir = File(privateDir, "native")
                runCatching {
                    nativeDir.mkdirs()
                    File(nativeDir, "current").writeText(nativeModBuild)
                    // An explicit selection resets the crash counter/set-aside notice.
                    File(nativeDir, "starts").delete()
                    File(nativeDir, "notice").delete()
                    Logger.info(TAG, "Staged native mod build: $nativeModBuild")
                }.onFailure {
                    Logger.warning(TAG, "Could not stage native mod build $nativeModBuild", it)
                }
            }
            // Strip the engine launcher UI from the launch path: with an
            // owner account (Microsoft/Ely federated into the engine store)
            // the engine's start() goes straight to the game when
            // `open_directly` is set or the `launcher-play` marker exists.
            // Zeryth's version manager now hosts every launcher area.
            runCatching {
                // Defaults only until the user makes their own choices:
                // open_directly defaults on fresh configs; the ZL2
                // monochrome theme (Urban Ash dark: bg #141313, surface
                // #201F1F, primary #C7C6C6) applies while the theme is
                // still the engine's untouched violet default. Both stay
                // editable in Engine Settings afterwards.
                val configFile = File(engineHome, RustContentStore.LAUNCHER_CONFIG_FILE)
                val cfg = RustContentStore.readLauncherConfig(engineHome)
                var changed = false
                // Repair legacy/incompatible fields: the engine parses the
                // whole config with from_value().unwrap_or_default(), so one
                // mistyped legacy field (e.g. from a Horizon-era config)
                // silently resets everything, theme included, to defaults.
                val validEnums = mapOf(
                    "renderer" to setOf("vulkan", "open-gl", "vulkan-compatibility"),
                    "orientation" to setOf(
                        "landscape", "portrait", "reverse-landscape",
                        "reverse-portrait", "auto"
                    ),
                    "input_host" to setOf("auto", "touch", "keyboard-mouse", "controller"),
                    "onboarding" to setOf("unseen", "pending", "chosen", "complete")
                )
                for ((key, valid) in validEnums) {
                    if (cfg.has(key) && cfg.optString(key) !in valid) {
                        cfg.remove(key)
                        changed = true
                    }
                }
                for (key in listOf("profile", "ui_scale_percent", "worker_limit", "render_scale")) {
                    if (cfg.has(key) && cfg.opt(key) !is Number) {
                        cfg.remove(key)
                        changed = true
                    }
                }
                if (cfg.has("aspect") && cfg.optString("aspect") !in
                    setOf("native", "wide", "classic", "square")
                ) {
                    cfg.remove("aspect")
                    changed = true
                }
                for (key in listOf(
                    "open_directly", "keypad_controls", "record_performance",
                    "super_perf_mode", "battery_perf_mode", "max_fps_mode",
                    "fast_chunk_upload", "experimental_leaf_culling",
                    "disable_launcher_animations", "disable_game_animations",
                    "avoid_cutout", "gpu_profile"
                )) {
                    if (cfg.has(key) && cfg.opt(key) !is Boolean) {
                        cfg.remove(key)
                        changed = true
                    }
                }
                for (key in listOf(
                    "name", "proxy", "last_name_changed", "custom_profile_name",
                    "custom_profile_desc", "preset_edit_mode"
                )) {
                    if (cfg.has(key) && !cfg.isNull(key) && cfg.opt(key) !is String) {
                        cfg.remove(key)
                        changed = true
                    }
                }
                // Theme subfields with wrong types also sink the whole parse.
                cfg.optJSONObject("theme")?.let { themeObj ->
                    val badTheme =
                        (themeObj.has("appearance") &&
                            themeObj.optString("appearance") !in setOf("dark", "light")) ||
                        (themeObj.has("background_mode") &&
                            themeObj.optString("background_mode") !in setOf("solid", "gradient")) ||
                        (themeObj.has("gradient_direction") &&
                            themeObj.optString("gradient_direction") !in
                                setOf("vertical", "horizontal", "diagonal-down", "diagonal-up")) ||
                        (themeObj.has("use_three_stops") &&
                            themeObj.opt("use_three_stops") !is Boolean) ||
                        (themeObj.has("gradient_mid_pos") &&
                            themeObj.opt("gradient_mid_pos") !is Number)
                    if (badTheme) {
                        cfg.remove("theme")
                        changed = true
                    }
                }
                if (!configFile.isFile) {
                    cfg.put("open_directly", true)
                    changed = true
                }
                val themePreset = cfg.optJSONObject("theme")?.optString("preset")
                val validPresets = setOf(
                    "obsidian-violet", "cyber-cyan", "emerald-forest", "crimson-ember",
                    "solar-gold", "sakura-rose", "daylight-frost", "custom"
                )
                if (!themePreset.isNullOrEmpty() && themePreset !in validPresets) {
                    cfg.remove("theme")
                    changed = true
                }
                val existingTheme = cfg.optJSONObject("theme")
                // Untouched = no marker from us yet, and not deliberately
                // themed: still on the violet preset and/or violet accent.
                val deliberate = existingTheme != null &&
                    existingTheme.optString("preset") != "obsidian-violet" &&
                    !existingTheme.optString("preset").isNullOrEmpty() &&
                    !existingTheme.optString("custom_accent_hex", "#9A7BFF")
                        .equals("#9A7BFF", ignoreCase = true) &&
                    !existingTheme.optString("custom_accent_hex", "#9A7BFF")
                        .equals("#C7C6C6", ignoreCase = true)
                val untouchedDefault = existingTheme == null ||
                    (!existingTheme.optBoolean("_zeryth_theme_default", false) && !deliberate)
                if (untouchedDefault) {
                    val theme = JSONObject()
                        .put("preset", "custom")
                        .put("appearance", "dark")
                        .put("background_mode", "solid")
                        .put("custom_bg_hex", "#141313")
                        .put("custom_surface_hex", "#201F1F")
                        .put("custom_accent_hex", "#C7C6C6")
                        .put("gradient_direction", "vertical")
                        .put("gradient_start_hex", "#1C1B1B")
                        .put("gradient_mid_hex", "#141313")
                        .put("gradient_end_hex", "#0B0B0B")
                        .put("gradient_mid_pos", 0.5)
                        .put("use_three_stops", false)
                        .put("_zeryth_theme_default", true)
                    cfg.put("theme", theme)
                    changed = true
                    Logger.info(TAG, "Staged default ZL2 theme (was: $existingTheme)")
                } else {
                    Logger.info(TAG, "Keeping existing engine theme: $existingTheme")
                }
                if (changed) {
                    RustContentStore.writeLauncherConfig(engineHome, cfg)
                }
                File(privateDir, "launcher-open").delete()
            }.onFailure {
                Logger.warning(TAG, "Could not stage direct-to-game launch", it)
            }
            // Account skin: online accounts with a snapshot URL are staged into
            // accounts.json (Account.skin) by writeEngineProfile. Local accounts
            // (and online accounts with no URL snapshot) wear the ZL wardrobe
            // skin through the engine's per-profile local skin contract:
            // <profile home>/sunrise-skins.json + <profile home>/skins/.
            // The engine enters profile_home(): engineHome for profile 0, else
            // engineHome/profiles/profile-<n> (ha_launcher/catalog.rs profile_home).
            runCatching {
                val profile = RustContentStore.readLauncherConfig(engineHome)
                    .optInt("profile", 0)
                val profileHome = if (profile == 0) {
                    engineHome
                } else {
                    File(engineHome, "profiles/profile-$profile")
                }
                account?.let {
                    profileHome.mkdirs()
                    stageAccountSkin(privateDir, profileHome, it)
                }
            }.onFailure {
                Logger.warning(TAG, "Could not stage account skin", it)
            }
            // Recorded for non-Activity callers (the engine's documents
            // provider runs in its own process and cannot see the intent
            // extra): StarlingActivity.sharedFolder falls back to this file.
            runCatching { File(privateDir, "zeryth-engine-home.txt").writeText(engineHome.absolutePath) }

            // Apply the persisted compiler choice at launch too (immediate
            // writes can be missed if the setting changed elsewhere).
            applyModBuildServer(
                context,
                RustContentStore.readLauncherConfig(gameHome)
                    .optString("mod_build_server", "starling")
            )
            val intent = Intent(context, io.github.juanluci.starling.GameActivity::class.java).apply {
                putExtra(EXTRA_HOME, engineHome.absolutePath)
                putExtra(EXTRA_VERSION_DIR, versionDir.absolutePath)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            null
        }.exceptionOrNull()?.also {
            Logger.error(TAG, "Failed to launch Rust engine", it)
        }?.let { it.message ?: "Failed to launch Rust Engine" }
    }

    /**
     * The version's game dir, mirroring `Version.getGameDir()`: version
     * folder when isolated, custom path when set, else the game home.
     * This is what makes saves/packs/shaders/screenshots shared with Java.
     */
    fun resolveEngineHome(gameHome: File, versionDir: File): File {
        val config = VersionConfig.parseConfig(versionDir)
        return when {
            config.isIsolation() -> versionDir
            config.customPath.isNotEmpty() -> File(config.customPath)
            else -> gameHome
        }
    }

    /**
     * Alias the installed (possibly renamed) version files to the plain
     * vanilla id at the game home: `versions/<id>/<id>.json` + `<id>.jar`
     * (link, copy only as fallback — shared storage denies symlinks).
     * When the engine home differs (isolated/custom), create real
     * versions/libraries/assets folders there; the v0.8.0 preparer
     * downloads official files into the private dir regardless.
     */
    internal fun stageVanillaLayout(
        gameHome: File,
        engineHome: File,
        versionDir: File,
        versionName: String,
        vanillaId: String
    ) {
        val targetDir = File(gameHome, "versions/$vanillaId")
        for (ext in listOf("json", "jar")) {
            val src = File(versionDir, "$versionName.$ext")
            val dst = File(targetDir, "$vanillaId.$ext")
            if (!src.isFile || dst.exists()) continue
            dst.parentFile?.mkdirs()
            runCatching {
                Files.createSymbolicLink(dst.toPath(), src.toPath())
            }.onFailure {
                src.inputStream().use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                }
            }
            Logger.info(TAG, "Staged $dst")
        }

        if (engineHome.absolutePath != gameHome.absolutePath) {
            // Symlinking the trees from the game home cannot work on
            // shared storage (FUSE denies symlink creation), and the
            // v0.8.0 preparer does not read a game-home layout: it
            // downloads the official files into the private dir. Create
            // real folders so the game dir has the vanilla shape, and
            // let the engine populate what it needs itself.
            for (name in listOf("versions", "libraries", "assets")) {
                File(engineHome, name).mkdirs()
            }
        }

        // Shared content folders (vanilla names): created here so both
        // engines see the same saves/packs/shaders/screenshots immediately.
        for (name in listOf("saves", "resourcepacks", "shaderpacks", "screenshots")) {
            File(engineHome, name).mkdirs()
        }
    }

    /**
     * Writes the engine session file for real accounts (Microsoft or Ely.by).
     * Local/offline accounts and unknown auth servers play offline via --name:
     * for local accounts that still syncs identity, since both engines derive
     * the vanilla offline UUID from the name (MD5 "OfflinePlayer:<name>").
     * Other auth servers cannot sync a session — the engine's join only
     * speaks the Microsoft and Ely.by endpoints. The engine refuses
     * group/world-readable or stale (>120s) session files, and deletes the
     * file after reading it, so it is rewritten on every launch.
     */
    internal fun writeSessionFile(privateDir: File, account: Account?): File? {
        if (account == null || account.isLocalAccount()) return null
        val token = account.accessToken
        if (token.isBlank() || token == "0") return null

        val userType = when {
            account.isMicrosoftAccount() -> "msa"
            account.otherBaseUrl?.contains("ely.by") == true -> "ely"
            else -> return null
        }

        val session = JSONObject().apply {
            put("name", account.username)
            put("uuid", account.profileId)
            put("access_token", token)
            put("user_type", userType)
            account.xUid?.takeIf { it.isNotBlank() && it != "0" }?.let { put("xuid", it) }
        }

        val file = File(privateDir, "zeryth-session.json")
        file.writeText(session.toString())
        runCatching { Os.chmod(file.absolutePath, 384) } // 0600
        // Also upsert the engine profile: the session file alone only sets the
        // in-memory auth session for this run — the engine's Accounts screen
        // lists sealed profiles (accounts.json + secrets/<key>.sealed), and
        // only a profile there gets renewed by the engine in the background.
        runCatching { writeEngineProfile(privateDir, account, userType) }
            .onFailure { Logger.warning(TAG, "Could not write engine account profile", it) }
        return file
    }

    /**
     * Upserts this account into the engine's profile store
     * (filesDir/accounts/accounts.json + secrets/<key>.sealed), selecting it.
     * The sealed payload replicates the shell's sealSecret format exactly:
     * Android Keystore alias `starling-account`, AES-256-GCM, bytes
     * `[ivLength][iv][ciphertext+tag]`, JSON
     * {provider, refresh_token, minecraft_token, minecraft_expires_at, xuid?}
     * (for Ely.by, refresh_token holds the authlib client token).
     * Skipped when no renewable token is available (session file still works).
     */
    private fun writeEngineProfile(privateDir: File, account: Account, userType: String) {
        val isEly = userType == "ely"
        val profileRefreshToken = if (isEly) account.clientToken else account.refreshToken
        if (profileRefreshToken.isBlank() || profileRefreshToken == "0") return
        val uuid = account.profileId.replace("-", "").lowercase()
        if (uuid.length != 32) return
        val key = if (isEly) "ely$uuid" else uuid

        val secrets = JSONObject().apply {
            put("provider", if (isEly) "ely" else "microsoft")
            put("refresh_token", profileRefreshToken)
            put("minecraft_token", account.accessToken)
            put("minecraft_expires_at", account.expiresAt / 1000L)
            account.xUid?.takeIf { it.isNotBlank() && it != "0" }?.let { put("xuid", it) }
        }
        val sealed = sealSecret(secrets.toString().toByteArray(Charsets.UTF_8)) ?: return

        val accountsDir = File(privateDir, "accounts")
        val secretsDir = File(accountsDir, "secrets").apply { mkdirs() }
        val sealedPart = File(secretsDir, "$key.sealed.part")
        sealedPart.writeBytes(sealed)
        if (!sealedPart.renameTo(File(secretsDir, "$key.sealed"))) {
            sealedPart.copyTo(File(secretsDir, "$key.sealed"), overwrite = true)
            sealedPart.delete()
        }

        val indexFile = File(accountsDir, "accounts.json")
        val root = runCatching { JSONObject(indexFile.readText()) }
            .getOrElse { JSONObject() }
        val accounts = root.optJSONArray("accounts") ?: JSONArray()
        // Engine Account.skin: Option<(String, String)> = [texture URL, "classic"|"slim"]
        // (starling-account/src/lib.rs Account). Written only when the account's
        // online wardrobe snapshot provides a URL; an existing entry's skin is
        // preserved when it does not. Cape is left alone: AccountCapeStore
        // exposes only resolved bytes/hash, no remote URL.
        val onlineSkin = onlineSkinEntry(account)
        var replaced = false
        for (i in 0 until accounts.length()) {
            val entry = accounts.optJSONObject(i) ?: continue
            val entryUuid = entry.optString("uuid").replace("-", "").lowercase()
            val entryProvider = entry.optString("provider", "microsoft")
            if (entryUuid == uuid && (entryProvider == "ely") == isEly) {
                entry.put("provider", if (isEly) "ely" else "microsoft")
                entry.put("uuid", uuid)
                entry.put("name", account.username)
                onlineSkin?.let { entry.put("skin", it) }
                replaced = true
            }
        }
        if (!replaced) {
            accounts.put(JSONObject().apply {
                put("provider", if (isEly) "ely" else "microsoft")
                put("uuid", uuid)
                put("name", account.username)
                onlineSkin?.let { put("skin", it) }
            })
        }
        root.put("accounts", accounts)
        root.put("selected", key)
        val indexPart = File(accountsDir, "accounts.json.part")
        indexPart.writeText(root.toString() + "\n")
        if (!indexPart.renameTo(indexFile)) {
            indexPart.copyTo(indexFile, overwrite = true)
            indexPart.delete()
        }
        Logger.info(TAG, "Synced engine account profile: ${account.username}")
    }

    /**
     * The account's active online wardrobe skin as the engine's accounts.json
     * `Account.skin` tuple ([texture URL, "classic"|"slim"]): the URL the engine
     * downloads for its Microsoft "Account Skin" (accounts::player_skin ->
     * own_skin.rs account_worn). Null when there is no snapshot or no URL, so
     * an existing entry is never clobbered.
     */
    private fun onlineSkinEntry(account: Account): JSONArray? = runCatching {
        val config = AccountSkinStore.listOnlineSkins(listOf(account))
            .firstOrNull { it.owner.uniqueUUID == account.uniqueUUID }
            ?.entry?.config ?: return@runCatching null
        val url = config.url
        if (url.isBlank()) return@runCatching null
        val model = if (config.model == WardrobeModel.SLIM) "slim" else "classic"
        JSONArray().put(url).put(model)
    }.onFailure {
        Logger.warning(TAG, "Could not read online skin snapshot for ${account.username}", it)
    }.getOrNull()

    /**
     * Stages the account's ZL wardrobe skin for a launch where accounts.json
     * carries no online skin URL (local account, or a snapshot without a URL).
     * The pinned engine reads local skins per profile from
     * `<profile home>/sunrise-skins.json`:
     * `{"<playerKey>": {"wardrobe": {"skin": "<file>", "model": "slim"|"classic"}}}`
     * (sunrise-client-render/src/own_skin.rs SkinChoice::for_game/read_choice,
     * read by gameplay own_skin.rs put_on_profile_skin -> own_skin_sprite), and
     * loads `<file>` from `<profile home>/skins/`. The stable per-account file
     * name is overwritten in place, and only the `wardrobe` key of this profile
     * is touched, preserving other profiles/fields. When an online URL exists
     * any earlier ZL fallback entry/file is removed so it cannot mask the
     * account skin (own_skin_sprite takes precedence over account_worn).
     */
    private fun stageAccountSkin(privateDir: File, profileHome: File, account: Account) {
        val fileName = zlSkinFileName(account)
        // The engine reads the entry under player_key() (or "" without one);
        // also clear any stale entry under the legacy resolveWardrobeKey key
        // (offline:<lowercase-name>) left by earlier staging.
        val legacyKey = RustContentStore.resolveWardrobeKey(
            privateDir, account.username.ifBlank { "Steve" }
        )
        val key = enginePlayerKey(privateDir)
        val cleanupKeys = listOf(key, legacyKey).distinct()
        val onlineUrl = runCatching {
            AccountSkinStore.listOnlineSkins(listOf(account))
                .firstOrNull { it.owner.uniqueUUID == account.uniqueUUID }
                ?.entry?.config?.url?.isNotBlank() == true
        }.onFailure {
            Logger.warning(TAG, "Could not read online skin snapshot for ${account.username}", it)
        }.getOrDefault(false)
        if (onlineUrl) {
            runCatching { removeStagedAccountSkin(profileHome, fileName, cleanupKeys) }
                .onFailure { Logger.warning(TAG, "Could not clear staged account skin", it) }
            return
        }
        val skin = runCatching { AccountSkinStore.currentSkin(account) }
            .onFailure {
                Logger.warning(TAG, "Could not resolve wardrobe skin for ${account.username}", it)
            }
            .getOrNull()
        if (skin == null || skin.bytes.isEmpty()) {
            runCatching { removeStagedAccountSkin(profileHome, fileName, cleanupKeys) }
                .onFailure { Logger.warning(TAG, "Could not clear staged account skin", it) }
            return
        }
        val model = if (skin.model == SkinModelType.ALEX) "slim" else "classic"
        val skinsDir = File(profileHome, RustContentStore.SKINS_DIR).apply { mkdirs() }
        val target = File(skinsDir, fileName)
        val imagePart = File(skinsDir, "$fileName.part")
        imagePart.writeBytes(skin.bytes)
        if (!imagePart.renameTo(target)) {
            imagePart.copyTo(target, overwrite = true)
            imagePart.delete()
        }
        val profiles = File(profileHome, RustContentStore.SKINS_PROFILES_FILE)
        val root = runCatching { JSONObject(profiles.readText()) }.getOrElse { JSONObject() }
        val entry = root.optJSONObject(key) ?: JSONObject().also { root.put(key, it) }
        val wardrobe = entry.optJSONObject("wardrobe") ?: JSONObject()
        wardrobe.put("skin", fileName)
        wardrobe.put("model", model)
        entry.put("wardrobe", wardrobe)
        val indexPart = File(profileHome, "${RustContentStore.SKINS_PROFILES_FILE}.part")
        indexPart.writeText(root.toString())
        if (!indexPart.renameTo(profiles)) {
            indexPart.copyTo(profiles, overwrite = true)
            indexPart.delete()
        }
        Logger.info(TAG, "Staged ZL account skin for ${account.username}: $fileName ($model, key=$key)")
    }

    /**
     * Removes this account's ZL fallback entry (and its PNG) from the profile,
     * under each candidate key (the engine's current player key and the legacy
     * resolveWardrobeKey key). Only an entry whose wardrobe.skin is our staged
     * file name is removed, so a user's own engine-side choice is preserved.
     */
    private fun removeStagedAccountSkin(profileHome: File, fileName: String, keys: List<String>) {
        File(File(profileHome, RustContentStore.SKINS_DIR), fileName).delete()
        val profiles = File(profileHome, RustContentStore.SKINS_PROFILES_FILE)
        if (!profiles.isFile) return
        val root = runCatching { JSONObject(profiles.readText()) }.getOrNull() ?: return
        var changed = false
        for (key in keys) {
            val entry = root.optJSONObject(key) ?: continue
            val wardrobe = entry.optJSONObject("wardrobe") ?: continue
            if (wardrobe.optString("skin") == fileName) {
                entry.remove("wardrobe")
                changed = true
            }
        }
        if (!changed) return
        val part = File(profileHome, "${RustContentStore.SKINS_PROFILES_FILE}.part")
        part.writeText(root.toString())
        if (!part.renameTo(profiles)) {
            part.copyTo(profiles, overwrite = true)
            part.delete()
        }
    }

    /**
     * The key the engine reads this profile's local skin entry under:
     * `SkinChoice::for_game(dir, accounts::player_key().as_deref())`
     * (sunrise-client-gameplay own_skin.rs put_on_profile_skin; render
     * own_skin.rs `read_profiles(dir).get(key.unwrap_or(""))`), where
     * `player_key()` is `Accounts::player().map(Player::key)`
     * (sunrise-client accounts.rs):
     * - `selected` names an account entry -> that account's key (`Account::key`,
     *   starling-account lib.rs: Microsoft `<uuid>`, Ely `ely<uuid>`); the
     *   engine build is the offline one (`OFFLINE = !STARLING_ONLINE`), so
     *   `allowed()` accepts every provider (lib.rs);
     * - else `offline_selected` names an entry in `offline` ->
     *   `offline:<exact stored name>` (profiles.rs Accounts::player/Player::key);
     * - else no playing profile -> `""` (for_game's `key.unwrap_or("")`).
     */
    private fun enginePlayerKey(privateDir: File): String {
        val index = File(privateDir, "accounts/accounts.json")
        if (!index.isFile) return ""
        val root = runCatching { JSONObject(index.readText()) }.getOrNull() ?: return ""
        // serde requires `accounts` (no default): without it the engine falls
        // back to a default Accounts, i.e. no selected profile.
        val accounts = root.optJSONArray("accounts") ?: return ""
        val selected = root.opt("selected") as? String ?: ""
        if (selected.isNotBlank()) {
            for (i in 0 until accounts.length()) {
                val entry = accounts.optJSONObject(i) ?: continue
                val uuid = entry.optString("uuid").replace("-", "").lowercase()
                val provider = entry.optString("provider", "microsoft")
                val key = if (provider == "ely") "ely$uuid" else uuid
                if (key == selected) return key
            }
        }
        val offlineSelected = root.opt("offline_selected") as? String ?: ""
        if (offlineSelected.isNotBlank()) {
            val offline = root.optJSONArray("offline")
            if (offline != null) {
                for (i in 0 until offline.length()) {
                    if (offline.optString(i) == offlineSelected) return "offline:$offlineSelected"
                }
            }
        }
        return ""
    }

    /** Stable per-account fallback skin file name (bounded: overwritten in place). */
    private fun zlSkinFileName(account: Account): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(account.uniqueUUID.toByteArray(Charsets.UTF_8))
        val tag = digest.take(8).joinToString("") {
            (it.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        return "wardrobe-zl-$tag.png"
    }

    /** Seals with the engine shell's Keystore key (get-or-create, same spec as StarlingActivity.secretKey). */
    private fun sealSecret(data: ByteArray): ByteArray? = runCatching {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(SECRET_KEY_ALIAS, null) as? SecretKey ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    SECRET_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(data)
        ByteArray(1 + iv.size + ciphertext.size).also { out ->
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(ciphertext, 0, out, 1 + iv.size, ciphertext.size)
        }
    }.getOrNull()
}

/** The Zeryth Compile worker, the "Zeryth Compiler" choice. */
internal const val ZERYTH_BUILD_SERVER = "https://starling-compile.johnrenonasuncion.workers.dev"

/**
 * Apply the compiler choice to the engine's runtime override file
 * (`<filesDir>/native/build-server`, read by native_builds.rs custom_server()).
 * Starling only deletes the file when it is ours, preserving a custom server
 * set through the engine's own dialog.
 */
internal fun applyModBuildServer(context: android.content.Context, value: String) {
    val file = java.io.File(context.filesDir, "native/build-server")
    if (value == "zeryth") {
        file.parentFile?.mkdirs()
        val current = runCatching { file.readText().trim() }.getOrNull()
        if (current != ZERYTH_BUILD_SERVER) {
            file.writeText(ZERYTH_BUILD_SERVER)
            android.util.Log.i("ZerythControls", "mod compiler=zeryth override written")
        }
    } else if (file.isFile &&
        runCatching { file.readText().trim() }.getOrNull() == ZERYTH_BUILD_SERVER
    ) {
        file.delete()
        android.util.Log.i("ZerythControls", "starling override cleared")
    }
}
