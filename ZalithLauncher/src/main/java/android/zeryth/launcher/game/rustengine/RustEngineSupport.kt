package android.zeryth.launcher.game.rustengine

/**
 * 支持 Rust 引擎（Starling/Horizon）的 Minecraft 版本白名单。
 * 引擎与 Java 版游戏文件格式绑定，新增版本支持时在此扩充。
 */
object RustEngineSupport {
    val supportedVersions = setOf("26.3")

    fun supports(gameVersion: String): Boolean = gameVersion in supportedVersions
}
