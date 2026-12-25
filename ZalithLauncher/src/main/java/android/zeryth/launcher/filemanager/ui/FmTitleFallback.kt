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

package android.zeryth.launcher.filemanager.ui

import java.nio.file.Path

/**
 * 文件管理器顶栏标题：优先当前目录名，其次可访问范围根目录名，最后回退到本地化根标签
 */
fun fmAppBarTitle(currentDir: Path?, rootDir: Path?, rootLabel: String): String =
    currentDir?.fileName?.toString() ?: rootDir?.fileName?.toString() ?: rootLabel
