package android.zeryth.launcher.game.rustengine

/**
 * Rust 引擎种类：Starling（原 Starling/Sunrise）与 Horizon。
 */
enum class RustEngineKind {
    STARLING,
    HORIZON
}

/**
 * 支持 Rust 引擎的 Minecraft 版本白名单（按引擎区分）。
 * 引擎与 Java 版游戏文件格式绑定，新增版本支持时在此扩充。
 */
object RustEngineSupport {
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
