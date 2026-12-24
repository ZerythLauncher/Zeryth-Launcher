package android.zeryth.launcher.game.crashdoctor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

object LogTailReader {
    const val DEFAULT_MAX_LINES = 4000
    const val MAX_LINE_LENGTH = 4096
    private const val CHUNK_SIZE = 8192

    suspend fun readTail(file: File, maxLines: Int = DEFAULT_MAX_LINES): List<String> =
        withContext(Dispatchers.IO) {
            if (maxLines <= 0) return@withContext emptyList()
            if (!file.exists() || !file.isFile || !file.canRead()) return@withContext emptyList()

            val chunks = ArrayList<ByteArray>()
            var newlineCount = 0
            var remainingBytes = 0L
            try {
                RandomAccessFile(file, "r").use { raf ->
                    val length = raf.length()
                    if (length <= 0L) return@withContext emptyList()
                    var pos = length
                    while (pos > 0L && newlineCount < maxLines) {
                        val readLen = minOf(CHUNK_SIZE.toLong(), pos).toInt()
                        pos -= readLen
                        val buf = ByteArray(readLen)
                        raf.seek(pos)
                        raf.readFully(buf)
                        chunks.add(buf)
                        for (b in buf) {
                            if (b == '\n'.code.toByte()) newlineCount++
                        }
                    }
                    remainingBytes = pos
                }
            } catch (_: Exception) {
                return@withContext emptyList()
            }

            val totalBytes = chunks.sumOf { it.size }
            val bytes = ByteArray(totalBytes)
            var offset = 0
            for (i in chunks.indices.reversed()) {
                val chunk = chunks[i]
                System.arraycopy(chunk, 0, bytes, offset, chunk.size)
                offset += chunk.size
            }

            var startIndex = 0
            if (remainingBytes > 0L) {
                val firstNewline = bytes.indexOf('\n'.code.toByte())
                startIndex = if (firstNewline >= 0) firstNewline + 1 else bytes.size
            }
            if (startIndex >= bytes.size) return@withContext emptyList()

            val text = String(bytes, startIndex, bytes.size - startIndex, Charsets.UTF_8)
            val parts = text.split('\n')
            val lines = ArrayList<String>(parts.size)
            val lastIndex = if (parts.isNotEmpty() && parts.last().isEmpty()) parts.size - 2 else parts.size - 1
            for (i in 0..lastIndex) {
                val raw = parts[i]
                val stripped = if (raw.endsWith('\r')) raw.dropLast(1) else raw
                lines.add(if (stripped.length > MAX_LINE_LENGTH) stripped.substring(0, MAX_LINE_LENGTH) else stripped)
            }
            if (lines.size > maxLines) lines.subList(lines.size - maxLines, lines.size).toList() else lines
        }
}
