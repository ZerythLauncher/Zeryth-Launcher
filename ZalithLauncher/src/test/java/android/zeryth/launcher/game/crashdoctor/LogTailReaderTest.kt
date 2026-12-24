package android.zeryth.launcher.game.crashdoctor

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogTailReaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun oversizedLogReturnsOnlyTrailingLinesWithoutOldSessionMarker() = runBlocking {
        val file = tempFolder.newFile("oversized.log")
        file.bufferedWriter().use { writer ->
            writer.write("java.lang.OutOfMemoryError OLD_SESSION\n")
            for (i in 1 until 60_000) {
                writer.write("line $i\n")
            }
        }

        val lines = LogTailReader.readTail(file, 500)

        assertEquals(500, lines.size)
        assertTrue(lines.none { it.contains("OLD_SESSION") })
        assertEquals("line 59500", lines.first())
        assertEquals("line 59999", lines.last())
    }

    @Test
    fun shorterThanMaxReturnsAllLinesInOrder() = runBlocking {
        val file = tempFolder.newFile("short.log")
        file.writeText("alpha\nbeta\ngamma")

        val lines = LogTailReader.readTail(file, 100)

        assertEquals(listOf("alpha", "beta", "gamma"), lines)
    }

    @Test
    fun handlesCrlfLineEndings() = runBlocking {
        val file = tempFolder.newFile("crlf.log")
        file.writeText("one\r\ntwo\r\nthree\r\n")

        val lines = LogTailReader.readTail(file, 10)

        assertEquals(listOf("one", "two", "three"), lines)
    }

    @Test
    fun emptyFileReturnsEmptyList() = runBlocking {
        val file = tempFolder.newFile("empty.log")

        assertEquals(emptyList<String>(), LogTailReader.readTail(file, 10))
    }

    @Test
    fun singleOneMegabyteLineIsTruncatedToMaxLineLength() = runBlocking {
        val file = tempFolder.newFile("long-line.log")
        file.writeText("x".repeat(1_000_000))

        val lines = LogTailReader.readTail(file, 10)

        assertEquals(1, lines.size)
        assertEquals(LogTailReader.MAX_LINE_LENGTH, lines.first().length)
        assertFalse(lines.first().isEmpty())
    }

    @Test
    fun missingFileReturnsEmptyList() = runBlocking {
        val file = File(tempFolder.root, "does-not-exist.log")

        assertEquals(emptyList<String>(), LogTailReader.readTail(file, 10))
    }
}
