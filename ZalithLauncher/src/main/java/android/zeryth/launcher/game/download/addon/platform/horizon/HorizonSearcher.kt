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

import android.zeryth.launcher.game.download.addon.platform.AbstractPlatformSearcher
import android.zeryth.launcher.game.download.addon.platform.Platform
import android.zeryth.launcher.game.download.addon.platform.PlatformClasses
import android.zeryth.launcher.game.download.addon.platform.PlatformSearchFilter
import android.zeryth.launcher.game.download.addon.platform.PlatformSortField
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModLoader
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonModpackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonResourcePackCategory
import android.zeryth.launcher.game.download.addon.platform.horizon.models.HorizonShadersCategory
import io.ktor.server.plugins.NotFoundException
import java.io.File
import java.security.MessageDigest

private fun HorizonProject.matchesPlatformClasses(classes: PlatformClasses): Boolean = when (classes) {
    PlatformClasses.MOD -> kind == "mod" || kind == "native-mod"
    PlatformClasses.MOD_PACK -> kind == "modpack"
    PlatformClasses.RESOURCE_PACK -> kind == "resourcepack"
    // Horizon's Shader Pack tab (?kind=shader) lists the `.hshader` shader projects.
    PlatformClasses.SHADERS -> kind == "shader"
    PlatformClasses.SAVES -> false
}

class HorizonSearcher : AbstractPlatformSearcher(
    platform = Platform.HORIZON,
    source = "Official Horizon"
) {
    override suspend fun searchAddons(
        query: String,
        searchFilter: PlatformSearchFilter,
        platformClasses: PlatformClasses
    ): HorizonSearchResult {
        val catalog = HorizonCatalogRepository.catalog()
        val gameFilter = searchFilter.gameVersion.trim()
        val loaderFilter = searchFilter.modloader as? HorizonModLoader
        val categoryFilters = searchFilter.categories.mapNotNull { category ->
            when (category) {
                is HorizonModCategory -> category.value
                is HorizonShadersCategory -> category.value
                is HorizonResourcePackCategory -> category.value
                is HorizonModpackCategory -> category.value
                else -> null
            }?.lowercase()
        }
        val trimmedQuery = query.trim()
        val queryLower = trimmedQuery.lowercase()
        val queryTokens = queryLower.split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        data class Candidate(
            val project: HorizonProject,
            val versions: List<HorizonVersion>,
            val score: Int
        )

        val candidates = mutableListOf<Candidate>()
        for (project in catalog.projects) {
            if (!project.matchesPlatformClasses(platformClasses)) continue
            if (catalog.isRevoked(project)) continue
            val supportedVersions = catalog.supportedVersions(project)
            if (supportedVersions.isEmpty()) continue

            if (gameFilter.isNotEmpty() &&
                supportedVersions.none { it.game.equals(gameFilter, ignoreCase = true) }
            ) continue
            if (loaderFilter != null &&
                supportedVersions.none { it.loader(project.kind) == loaderFilter }
            ) continue
            if (categoryFilters.isNotEmpty()) {
                val projectCategories = project.categories.map { it.lowercase() }.toSet()
                if (!categoryFilters.all { it in projectCategories }) continue
            }

            var score = 0
            if (queryTokens.isNotEmpty()) {
                val name = project.name.lowercase()
                val id = project.id.lowercase()
                val summary = project.summary.lowercase()
                val description = project.description.lowercase()
                val tags = project.tags.joinToString(" ").lowercase()
                val categories = project.categories.joinToString(" ").lowercase()
                val authors = (project.authors + project.owners).joinToString(" ").lowercase()
                val haystack = listOf(name, id, summary, description, tags, categories, authors)
                    .joinToString("\n")
                if (queryTokens.any { it !in haystack }) continue
                if (name == queryLower) score += 1000
                if (name.startsWith(queryLower)) score += 600
                if (queryLower in name) score += 400
                if (queryLower in id) score += 300
                if (queryLower in tags || queryLower in categories) score += 200
                if (queryLower in summary) score += 100
                if (queryLower in description) score += 50
                if (queryLower in authors) score += 25
                queryTokens.forEach { token ->
                    if (token in name) score += 40
                    if (token in summary) score += 15
                    if (token in tags || token in categories) score += 15
                }
            }
            candidates += Candidate(project, supportedVersions, score)
        }

        val sorted = when (searchFilter.sortField) {
            PlatformSortField.RELEVANCE -> {
                if (queryLower.isEmpty()) {
                    candidates.sortedWith(
                        compareByDescending<Candidate> { it.project.downloads }
                            .thenBy { it.project.name.lowercase() }
                    )
                } else {
                    candidates.sortedWith(
                        compareByDescending<Candidate> { it.score }
                            .thenByDescending { it.project.downloads }
                            .thenBy { it.project.name.lowercase() }
                    )
                }
            }
            PlatformSortField.DOWNLOADS -> candidates.sortedWith(
                compareByDescending<Candidate> { it.project.downloads }
                    .thenBy { it.project.name.lowercase() }
            )
            PlatformSortField.POPULARITY -> candidates.sortedWith(
                compareByDescending<Candidate> { it.project.stars ?: -1L }
                    .thenByDescending { it.project.downloads }
                    .thenBy { it.project.name.lowercase() }
            )
            PlatformSortField.NEWEST -> candidates.sortedWith(
                compareByDescending<Candidate> {
                    it.versions.minOfOrNull { version -> version.published }.orEmpty()
                }.thenByDescending { it.project.downloads }
                    .thenBy { it.project.name.lowercase() }
            )
            PlatformSortField.UPDATED -> candidates.sortedWith(
                compareByDescending<Candidate> {
                    it.versions.maxOfOrNull { version -> version.published }.orEmpty()
                }.thenByDescending { it.project.downloads }
                    .thenBy { it.project.name.lowercase() }
            )
        }

        val offset = searchFilter.index.coerceAtLeast(0)
        val limit = searchFilter.limit.coerceAtLeast(1)
        val page = sorted.drop(offset).take(limit).map { candidate ->
            HorizonProjectSearchData(candidate.project, candidate.versions)
        }
        return HorizonSearchResult(
            hits = page,
            offset = offset,
            limit = limit,
            totalHits = sorted.size
        )
    }

    override suspend fun getProject(projectID: String): HorizonSingleProject {
        val catalog = HorizonCatalogRepository.catalog()
        val project = catalog.project(projectID)
            ?: throw NotFoundException("Horizon project not found: $projectID")
        if (project.classesOrNull() == null) {
            throw NotFoundException("Horizon project has an unsupported type: $projectID")
        }
        val versions = catalog.supportedVersions(project)
        if (versions.isEmpty()) {
            throw NotFoundException("Horizon project has no compatible versions: $projectID")
        }
        return HorizonSingleProject(project, versions)
    }

    override suspend fun getVersions(
        projectID: String,
        pageCallback: (chunk: Int, page: Int) -> Unit
    ): List<HorizonPlatformVersion> {
        val catalog = HorizonCatalogRepository.catalog()
        val project = catalog.project(projectID)
            ?: throw NotFoundException("Horizon project not found: $projectID")
        return catalog.supportedVersions(project)
            .sortedByDescending { it.published }
            .map { HorizonPlatformVersion(project, it) }
    }

    suspend fun getVersion(versionID: String): HorizonPlatformVersion {
        val (projectId, versionValue) = parseHorizonVersionId(versionID)
            ?: throw NotFoundException("Invalid Horizon version id: $versionID")
        val catalog = HorizonCatalogRepository.catalog()
        val project = catalog.project(projectId)
            ?: throw NotFoundException("Horizon project not found: $projectId")
        val version = catalog.supportedVersions(project)
            .firstOrNull { it.version == versionValue }
            ?: throw NotFoundException("Horizon version not found: $versionID")
        return HorizonPlatformVersion(project, version)
    }

    override suspend fun getVersionByLocalFile(
        file: File,
        sha1: String
    ): HorizonPlatformVersion? {
        if (!file.isFile) return null
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        val catalog = HorizonCatalogRepository.catalog()
        for (project in catalog.projects) {
            val supported = catalog.supportedVersions(project)
            val version = supported.firstOrNull { it.file.sha256 == sha256 } ?: continue
            return HorizonPlatformVersion(project, version)
        }
        return null
    }
}
