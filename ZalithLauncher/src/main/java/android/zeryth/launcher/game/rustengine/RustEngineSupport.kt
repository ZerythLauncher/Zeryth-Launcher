package android.zeryth.launcher.game.rustengine

import com.google.gson.annotations.SerializedName

/**
 * Rust 引擎种类：Starling（原 Starling/Sunrise）与 Horizon。
 * 枚举常量必须带 @SerializedName：VersionConfig 用 Gson 持久化 rustEngineKind，
 * Gson 2.15 的 EnumTypeAdapter 通过反射枚举常量字段读取常量；未标注时 R8
 * 会移除未被直接引用的常量字段（实测 HORIZON 被移除），导致写出 null。
 */
enum class RustEngineKind {
    @SerializedName("STARLING")
    STARLING,
    @SerializedName("HORIZON")
    HORIZON
}

/**
 * 支持 Rust 引擎的 Minecraft 版本白名单（按引擎区分）。
 * 引擎与 Java 版游戏文件格式绑定，新增版本支持时在此扩充。
 */
object RustEngineSupport {
    /**
     * Current pinned release numbers shown in the game download cards.
     * Update the single value when bumping the engine pin; never keep old entries.
     */
    const val STARLING_RELEASE_VERSION = "0.9.3"
    const val HORIZON_RELEASE_VERSION = "0.2.179"

    fun releaseVersion(kind: RustEngineKind): String = when (kind) {
        RustEngineKind.STARLING -> STARLING_RELEASE_VERSION
        RustEngineKind.HORIZON -> HORIZON_RELEASE_VERSION
    }

    fun versionsFor(kind: RustEngineKind): Set<String> = when (kind) {
        RustEngineKind.STARLING -> setOf("26.3")
        RustEngineKind.HORIZON -> setOf("26.4.1")
    }

    fun supports(kind: RustEngineKind, gameVersion: String): Boolean =
        gameVersion in versionsFor(kind)

    /** 任一 Rust 引擎支持的版本（用于版本列表的 Rust Engine 标签过滤）。 */
    fun supportsAny(gameVersion: String): Boolean =
        RustEngineKind.entries.any { supports(it, gameVersion) }
}
