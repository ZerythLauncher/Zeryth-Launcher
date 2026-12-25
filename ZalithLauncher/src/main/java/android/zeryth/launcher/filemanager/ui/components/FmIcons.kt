/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package android.zeryth.launcher.filemanager.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import android.zeryth.launcher.R
import android.zeryth.launcher.filemanager.logic.entry.ArchiveType
import android.zeryth.launcher.filemanager.ui.theme.fmOnItemColor

/**
 * 条目类型对应的图标（旧版轮廓风格）。
 * APK / AUDIO / VIDEO 暂无对应轮廓资源，保留当前图标。
 */
private enum class FmFileIcon(
    @DrawableRes val iconRes: Int
) {
    DIRECTORY(R.drawable.ic_folder_outlined),
    ARCHIVE(R.drawable.ic_folder_zip_outlined),
    JAR(R.drawable.ic_java),
    APK(R.drawable.ic_android_filled),
    CODE(R.drawable.ic_code),
    TEXT(R.drawable.ic_article_outlined),
    IMAGE(R.drawable.ic_image_outlined),
    AUDIO(R.drawable.ic_audio_file_filled),
    VIDEO(R.drawable.ic_movie_filled),
    UNKNOWN(R.drawable.ic_description_outlined);

    companion object {
        fun of(name: String): FmFileIcon {
            if (ArchiveType.of(name) != null) return ARCHIVE

            return when (name.substringAfterLast('.', "").lowercase()) {
                "jar" -> JAR
                "apk" -> APK
                "java", "kt", "kts", "c", "cpp", "h", "js", "ts", "py", "sh", "xml", "html", "css",
                "json", "yaml", "yml", "toml", "ini", "cfg" -> CODE
                "txt", "log", "md" -> TEXT
                "png", "jpg", "jpeg", "gif", "bmp", "webp", "svg" -> IMAGE
                "mp3", "wav", "ogg", "flac", "m4a", "aac" -> AUDIO
                "mp4", "mkv", "avi", "mov", "webm" -> VIDEO
                else -> UNKNOWN
            }
        }
    }
}

object FmIcons {
    /** 根据条目类型与扩展名显示对应图标 */
    @Composable
    fun IconFor(
        name: String,
        isDirectory: Boolean,
        modifier: Modifier = Modifier,
    ) {
        val style = if (isDirectory) FmFileIcon.DIRECTORY else FmFileIcon.of(name)
        Icon(
            modifier = modifier.size(32.dp),
            painter = painterResource(style.iconRes),
            contentDescription = null,
            tint = fmOnItemColor()
        )
    }
}