package android.zeryth.launcher.filemanager

import android.zeryth.launcher.filemanager.ui.fmAppBarTitle
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 纯函数标题回退测试。
 *
 * 注意：当前 CI 只运行 `--tests "android.zeryth.launcher.game.crashdoctor.*"`
 * （.github/workflows/build.yml:312），因此本测试在没有 JDK 的本地环境或
 * 未放宽 CI 过滤规则前不会在 CI 中执行。
 */
class FmTitleFallbackTest {

    @Test
    fun currentDirNameWins() {
        assertEquals(
            "b",
            fmAppBarTitle(Path.of("/a/b"), Path.of("/a"), "Root")
        )
    }

    @Test
    fun fallsBackToRootDirName() {
        assertEquals(
            "a",
            fmAppBarTitle(null, Path.of("/a"), "Root")
        )
    }

    @Test
    fun fallsBackToLocalizedLabel() {
        assertEquals(
            "Root",
            fmAppBarTitle(null, null, "Root")
        )
    }

    @Test
    fun rootPathHasNoFileNameFallsThrough() {
        assertEquals(
            "Root",
            fmAppBarTitle(Path.of("/"), null, "Root")
        )
    }
}
