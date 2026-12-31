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

package android.zeryth.launcher.game.download.addon.platform.horizon

import android.zeryth.launcher.game.download.addon.platform.Platform
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.download.addon.platform.PlatformDependencyType
import android.zeryth.launcher.game.download.addon.platform.PlatformDisplayLabel
import android.zeryth.launcher.game.download.addon.platform.PlatformFilterCode
import android.zeryth.launcher.game.download.addon.platform.PlatformProject
import android.zeryth.launcher.game.download.addon.platform.PlatformReleaseType
import android.zeryth.launcher.game.download.addon.platform.PlatformSearchData
import android.zeryth.launcher.game.download.addon.platform.PlatformSearchResult
import android.zeryth.launcher.game.download.addon.platform.PlatformVersion
import android.zeryth.launcher.game.download.addon.platform.UnsupportedClassesException
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModLoader
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModpackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonResourcePackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonShadersCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.toHorizonModCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.toHorizonModpackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.toHorizonResourcePackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.toHorizonShadersCategory
import android.zeryth.launcher.ui.screens.content.download.addon.elements.AddonPage
import android.zeryth.launcher.utils.string.parseInstantOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

fun horizonVersionId(projectId: String, version: String): String = "$projectId@$version"

fun parseHorizonVersionId(versionId: String): Pair<String, String>? {
    val at = versionId.lastIndexOf('@')
    if (at <= 0 || at == versionId.lastIndex) return null
    val projectId = versionId.substring(0, at)
    val version = versionId.substring(at + 1)
    if (projectId.isBlank() || version.isBlank()) return null
    return projectId to version
}

private fun parseHorizonInstant(text: String): Instant {
    if (text.isBlank()) return Instant.EPOCH
    parseInstantOrNull(text)?.let { return it }
    return runCatching {
        LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant()
    }.getOrDefault(Instant.EPOCH)
}

private fun releaseTypeOf(version: String): PlatformReleaseType {
    val lower = version.lowercase()
    return when {
        "alpha" in lower -> PlatformReleaseType.ALPHA
        "beta" in lower || "-rc" in lower || "preview" in lower || "-pre" in lower ->
            PlatformReleaseType.BETA
        else -> PlatformReleaseType.RELEASE
    }
}

fun HorizonProject.classesOrNull(): PlatformClasses? = when (kind) {
    "native-mod", "mod" -> PlatformClasses.MOD
    "modpack" -> PlatformClasses.MOD_PACK
    "resourcepack" -> PlatformClasses.RESOURCE_PACK
    "shader", "shaderpack" -> PlatformClasses.SHADERS
    else -> null
}

private fun HorizonProject.displayAuthors(): List<String>? =
    (authors.ifEmpty { owners }).takeIf { it.isNotEmpty() }

private fun HorizonProject.displayCategories(classes: PlatformClasses): List<PlatformFilterCode>? {
    val codes: List<PlatformFilterCode> = when (classes) {
        PlatformClasses.MOD -> categories
            .mapNotNull { it.toHorizonModCategory() }
            .distinct()
            .sortedBy { it.index() }
        PlatformClasses.SHADERS -> categories
            .mapNotNull { it.toHorizonShadersCategory() }
            .distinct()
            .sortedBy { it.index() }
        PlatformClasses.RESOURCE_PACK -> categories
            .mapNotNull { it.toHorizonResourcePackCategory() }
            .distinct()
            .sortedBy { it.index() }
        PlatformClasses.MOD_PACK -> categories
            .mapNotNull { it.toHorizonModpackCategory() }
            .distinct()
            .sortedBy { it.index() }
        else -> return null
    }
    return codes.take(4).takeIf { it.isNotEmpty() }
}

private fun HorizonProject.versionLoaders(versions: List<HorizonVersion>): List<PlatformDisplayLabel>? {
    if (kind != "mod" && kind != "native-mod") return null
    return versions.asSequence()
        .map { it.loader(kind) }
        .distinctBy { it.ordinal }
        .sortedBy { it.index() }
        .toList()
        .takeIf { it.isNotEmpty() }
}

data class HorizonProjectSearchData(
    val project: HorizonProject,
    val versions: List<HorizonVersion>
) : PlatformSearchData {
    override fun platform(): Platform = Platform.HORIZON

    override fun platformId(): String = project.id

    override fun platformTitle(): String = project.name

    override fun platformDescription(): String = project.summary

    override fun platformAuthors(): List<String>? = project.displayAuthors()

    override fun platformIconUrl(): String? = project.icon

    override fun platformDownloadCount(): Long = project.downloads

    override fun platformFollows(): Long? = project.stars

    override fun platformModLoaders(): List<PlatformDisplayLabel>? =
        project.versionLoaders(versions)

    override fun platformCategories(classes: PlatformClasses): List<PlatformFilterCode>? =
        project.displayCategories(classes)
}

class HorizonSingleProject(
    val project: HorizonProject,
    val versions: List<HorizonVersion>
) : PlatformProject {
    override fun platform(): Platform = Platform.HORIZON

    override fun platformId(): String = project.id

    override fun platformClasses(defaultClasses: PlatformClasses): PlatformClasses =
        project.classesOrNull() ?: defaultClasses

    override fun platformSlug(): String = project.id

    override fun platformIconUrl(): String? = project.icon

    override fun platformTitle(): String = project.name

    override fun platformSummary(): String = project.summary

    override fun platformAuthors(): List<String>? = project.displayAuthors()

    override fun platformDownloadCount(): Long = project.downloads

    override fun platformFollows(): Long? = project.stars

    override fun platformModLoaders(): List<PlatformDisplayLabel>? =
        project.versionLoaders(versions)

    override fun platformAvailable(): Boolean = project.classesOrNull() != null

    override fun checkClasses() {
        if (project.classesOrNull() == null) throw UnsupportedClassesException(project.kind)
    }

    override fun platformCategories(classes: PlatformClasses): List<PlatformFilterCode>? =
        project.displayCategories(classes)

    override fun platformUrls(defaultClasses: PlatformClasses): PlatformProject.Urls =
        PlatformProject.Urls(
            projectUrl = "https://playhorizon.dev/mods",
            sourceUrl = project.source.takeIf { it.isNotBlank() }
        )

    override fun platformScreenshots(): List<PlatformProject.Screenshot> =
        project.screenshots.map { PlatformProject.Screenshot(imageUrl = it) }
}

class HorizonPlatformVersion(
    val project: HorizonProject,
    val catalogVersion: HorizonVersion
) : PlatformVersion {
    private var initializedFile: HorizonFile? = null

    override suspend fun initFile(currentProjectId: String): Boolean {
        val file = catalogVersion.file
        if (!file.url.startsWith("https://") || file.sha256.length != 64 || file.size <= 0L) {
            return false
        }
        initializedFile = file
        return true
    }

    private fun file(): HorizonFile = initializedFile ?: catalogVersion.file

    override fun platform(): Platform = Platform.HORIZON

    override fun platformId(): String = horizonVersionId(project.id, catalogVersion.version)

    override fun platformProjectId(): String = project.id

    override fun platformDisplayName(): String = catalogVersion.version

    override fun platformFileName(): String = file().name

    override fun platformGameVersion(): Array<String> =
        catalogVersion.game.takeIf { it.isNotBlank() }?.let { arrayOf(it) } ?: emptyArray()

    override fun platformLoaders(): List<PlatformDisplayLabel> =
        if (project.classesOrNull() == PlatformClasses.MOD) {
            listOf(catalogVersion.loader(project.kind))
        } else {
            emptyList()
        }

    override fun platformReleaseType(): PlatformReleaseType =
        releaseTypeOf(catalogVersion.version)

    override fun platformDependencies(): List<PlatformVersion.PlatformDependency> {
        if (project.kind == "modpack") return emptyList()
        val out = mutableListOf<PlatformVersion.PlatformDependency>()
        fun add(dep: HorizonDependency, exactAlways: Boolean) {
            if (dep.id.isBlank()) return
            val exactVersion = when {
                dep.version.startsWith("=") -> dep.version.removePrefix("=").trim()
                exactAlways -> dep.version.trim()
                else -> ""
            }
            val versionId = exactVersion.takeIf { it.isNotBlank() }
                ?.let { horizonVersionId(dep.id, it) }
            out += PlatformVersion.PlatformDependency(
                platform = Platform.HORIZON,
                projectId = dep.id,
                versionId = versionId,
                type = PlatformDependencyType.REQUIRED
            )
        }
        catalogVersion.dependencies.forEach { add(it, exactAlways = false) }
        catalogVersion.requires.forEach { add(it, exactAlways = true) }
        return out.distinctBy { "${it.projectId}/${it.versionId.orEmpty()}" }
    }

    override fun platformDownloadCount(): Long = project.downloads

    override fun platformDownloadUrl(): String = file().url

    override fun platformDatePublished(): Instant =
        parseHorizonInstant(catalogVersion.published)

    override fun platformSha1(): String? = null

    override fun platformSha256(): String = file().sha256

    override fun platformFileSize(): Long = file().size

    override fun platformVersion(): String = catalogVersion.version
}

fun PlatformVersion.isHorizonNativeMod(): Boolean =
    this is HorizonPlatformVersion && project.kind == "native-mod"

class HorizonSearchResult(
    val hits: List<HorizonProjectSearchData>,
    val offset: Int,
    val limit: Int,
    val totalHits: Int
) : PlatformSearchResult {
    override fun getAddonPage(classes: PlatformClasses): AddonPage {
        val data = hits.map { it to null }
        return AddonPage(
            pageNumber = if (limit > 0) offset / limit + 1 else 1,
            pageIndex = offset,
            totalPage = if (limit > 0) (totalHits + limit - 1) / limit else 0,
            isLastPage = offset + limit >= totalHits,
            data = data
        )
    }

    override fun processChineseSearchResults(
        searchFilter: String,
        classes: PlatformClasses
    ): PlatformSearchResult = this
}
