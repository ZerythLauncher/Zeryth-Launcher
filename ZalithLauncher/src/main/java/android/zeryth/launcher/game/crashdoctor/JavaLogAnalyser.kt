package android.zeryth.launcher.game.crashdoctor

object JavaLogAnalyser {
    private const val MAX_EVIDENCE_LINES = 3

    private val MIXIN_MARKERS = listOf(
        "Mixin apply failed",
        "MixinTransformerError",
        "org.spongepowered.asm.mixin.transformer.throwables",
    )

    private val NO_SUCH_METHOD_MARKERS = listOf("NoSuchMethodError")

    private val NO_CLASS_DEF_FOUND_MARKERS = listOf("NoClassDefFoundError")

    private val WRONG_MINECRAFT_VERSION_MARKERS = listOf(
        "Incompatible mod set detected",
        "which is incompatible!",
    )

    private val WRONG_MINECRAFT_VERSION_LOWERCASE_ALL = listOf(
        "requires version",
        "minecraft",
    )

    private val WRONG_MOD_LOADER_LOWERCASE_ANY = listOf(
        "missing mods.toml",
        "missing fabric.mod.json",
        "missing quilt.mod.json",
    )

    private val MISSING_DEPENDENCY_MARKERS = listOf(
        "requires mod",
        "Missing or unsupported mandatory dependencies",
    )

    private val WRONG_JAVA_VERSION_MARKERS = listOf(
        "UnsupportedClassVersionError",
        "class file version",
    )

    private val OUT_OF_MEMORY_MARKERS = listOf("OutOfMemoryError")

    private val RENDERER_FAILURE_MARKERS = listOf(
        "GLFWError",
        "Failed to create window",
        "glfwInit failed",
        "Failed to initialize GLFW",
        "Could not create window",
        "No GL context available",
        "vkCreateInstance failed",
        "Failed to create Vulkan instance",
    )

    private val INVALID_JVM_ARGUMENTS_MARKERS = listOf(
        "Unrecognized option",
        "Error occurred during initialization of VM",
        "Could not create the Java Virtual Machine",
        "Invalid initial heap size",
        "Malformed option",
        "Unrecognized VM option",
    )

    private val SKIP_LABELS = setOf("OptiFine", "LiteLoader", "Pack")

    private val FABRIC_FAMILY = setOf("Fabric", "Legacy Fabric", "Babric")

    private class Rule(
        val cause: CrashCause,
        val markers: List<String>,
        val attachMod: Boolean,
        val lowercaseAll: List<String> = emptyList(),
        val lowercaseAny: List<String> = emptyList(),
    )

    private val RULES = listOf(
        Rule(CrashCause.MIXIN_FAILURE, MIXIN_MARKERS, attachMod = true),
        Rule(CrashCause.NO_SUCH_METHOD, NO_SUCH_METHOD_MARKERS, attachMod = true),
        Rule(CrashCause.NO_CLASS_DEF_FOUND, NO_CLASS_DEF_FOUND_MARKERS, attachMod = true),
        Rule(
            CrashCause.WRONG_MINECRAFT_VERSION,
            WRONG_MINECRAFT_VERSION_MARKERS,
            attachMod = true,
            lowercaseAll = WRONG_MINECRAFT_VERSION_LOWERCASE_ALL,
        ),
        Rule(
            CrashCause.WRONG_MOD_LOADER,
            emptyList(),
            attachMod = true,
            lowercaseAny = WRONG_MOD_LOADER_LOWERCASE_ANY,
        ),
        Rule(CrashCause.MISSING_DEPENDENCY, MISSING_DEPENDENCY_MARKERS, attachMod = false),
        Rule(CrashCause.WRONG_JAVA_VERSION, WRONG_JAVA_VERSION_MARKERS, attachMod = false),
        Rule(CrashCause.OUT_OF_MEMORY, OUT_OF_MEMORY_MARKERS, attachMod = false),
        Rule(CrashCause.RENDERER_FAILURE, RENDERER_FAILURE_MARKERS, attachMod = false),
        Rule(CrashCause.INVALID_JVM_ARGUMENTS, INVALID_JVM_ARGUMENTS_MARKERS, attachMod = false),
    )

    private data class FindingBuilder(
        val cause: CrashCause,
        var subject: String,
        var fix: CrashFix,
        val evidence: MutableList<String>,
    )

    private data class Key(val cause: CrashCause, val subject: String)

    fun analyse(
        lines: List<String>,
        mods: List<ModSummary>,
        instanceMinecraftVersion: String? = null,
        instanceLoaderLabel: String? = null,
        instanceConfig: InstanceConfig? = null,
    ): List<CrashFinding> {
        val findings = LinkedHashMap<Key, FindingBuilder>()

        for (line in lines) {
            for (rule in RULES) {
                val marker = matchRule(rule, line) ?: continue
                val matchedMod = if (rule.attachMod) findModInLine(line, mods) else null
                val subject = matchedMod?.id ?: marker
                val fix = if (matchedMod != null) CrashFix.DisableMod(matchedMod.id) else CrashFix.None
                val key = Key(rule.cause, subject)
                val existing = findings[key]
                if (existing == null) {
                    findings[key] = FindingBuilder(
                        cause = rule.cause,
                        subject = subject,
                        fix = fix,
                        evidence = mutableListOf(line),
                    )
                } else {
                    if (existing.fix == CrashFix.None && fix != CrashFix.None) {
                        existing.fix = fix
                    }
                    if (existing.evidence.size < MAX_EVIDENCE_LINES) {
                        existing.evidence.add(line)
                    }
                }
                break
            }
        }

        val result = findings.values.map { builder ->
            CrashFinding(
                cause = builder.cause,
                subject = builder.subject,
                evidence = builder.evidence.toList(),
                fix = builder.fix,
            )
        }
        val base = result + analyseInventory(mods, instanceMinecraftVersion, instanceLoaderLabel, instanceConfig)
        return if (base.isNotEmpty()) base else listOfNotNull(fallbackUnknownFinding(lines))
    }

    private fun fallbackUnknownFinding(lines: List<String>): CrashFinding? {
        val exceptionToken = Regex("""[\w.$]+(?:Exception|Error)\b""")
        fun candidate(line: String): Boolean {
            val t = line.trim()
            if (t.startsWith("at ")) return false
            if (t.startsWith("Caused by:")) return true
            if (line.contains("Exception in thread")) return true
            if (line.contains("/FATAL]")) return true
            if (line.contains("/ERROR]")) return true
            return exceptionToken.containsMatchIn(line) && line.contains(":")
        }
        val idx = lines.indexOfLast { candidate(it) }
        if (idx < 0) return null
        val headline = lines[idx]
        val subject = exceptionToken.find(headline)?.value?.substringAfterLast('.')?.takeIf { it.isNotBlank() }
            ?: "Unknown crash"
        val evidence = buildList {
            add(headline)
            addAll(lines.drop(idx + 1).filter { it.isNotBlank() }.take(3))
        }
        return CrashFinding(
            cause = CrashCause.UNKNOWN_CRASH,
            subject = subject,
            evidence = evidence,
            fix = CrashFix.None,
        )
    }

    fun analyseInventory(
        mods: List<ModSummary>,
        instanceMinecraftVersion: String? = null,
        instanceLoaderLabel: String? = null,
        instanceConfig: InstanceConfig? = null,
    ): List<CrashFinding> {
        val enabledById = LinkedHashMap<String, MutableList<ModSummary>>()
        for (mod in mods) {
            if (!mod.enabled) continue
            if (mod.id.isBlank()) continue
            enabledById.getOrPut(mod.id) { mutableListOf() }.add(mod)
        }
        val duplicates = enabledById
            .filterValues { it.size >= 2 }
            .map { (id, copies) ->
                CrashFinding(
                    cause = CrashCause.DUPLICATE_MOD_ID,
                    subject = id,
                    evidence = copies.map { it.filePath },
                    fix = CrashFix.DisableMod(id),
                )
            }

        val mismatches = mutableListOf<CrashFinding>()
        for (mod in mods) {
            if (!mod.enabled) continue
            if (mod.id.isBlank()) continue

            if (instanceMinecraftVersion != null) {
                val depends = mod.minecraftDepends
                if (!depends.isNullOrBlank() && !satisfies(depends, instanceMinecraftVersion)) {
                    mismatches += CrashFinding(
                        cause = CrashCause.WRONG_MINECRAFT_VERSION,
                        subject = mod.id,
                        evidence = listOf(
                            mod.filePath,
                            "Requires Minecraft: $depends",
                            "Instance Minecraft: $instanceMinecraftVersion",
                        ),
                        fix = CrashFix.DisableMod(mod.id),
                    )
                }
            }

            if (!instanceLoaderLabel.isNullOrBlank() && instanceLoaderLabel !in SKIP_LABELS) {
                val supported = mod.supportedLoaders
                    .ifEmpty { listOf(mod.loaderLabel) }
                    .filter { it.isNotBlank() }
                if (
                    supported.isNotEmpty() &&
                    supported.none { it in SKIP_LABELS } &&
                    !compatibleLoader(instanceLoaderLabel, supported)
                ) {
                    mismatches += CrashFinding(
                        cause = CrashCause.WRONG_MOD_LOADER,
                        subject = mod.id,
                        evidence = listOf(
                            mod.filePath,
                            "Built for loader: ${supported.joinToString(", ")}",
                            "Instance loader: $instanceLoaderLabel",
                        ),
                        fix = CrashFix.DisableMod(mod.id),
                    )
                }
            }
        }

        val configFindings = mutableListOf<CrashFinding>()
        if (instanceConfig != null) {
            if (instanceMinecraftVersion != null) {
                val label = instanceConfig.rendererLabel?.takeIf { it.isNotBlank() }
                val min = instanceConfig.rendererMinMinecraft
                val max = instanceConfig.rendererMaxMinecraft
                if (min != null || max != null) {
                    val violated = mutableListOf<String>()
                    if (min != null && compareVersions(instanceMinecraftVersion, min) < 0) {
                        violated += "Supports Minecraft >= $min"
                    }
                    if (max != null && compareVersions(instanceMinecraftVersion, max) > 0) {
                        violated += "Supports Minecraft <= $max"
                    }
                    if (violated.isNotEmpty()) {
                        val evidence = mutableListOf<String>()
                        if (label != null) evidence += "Renderer: $label"
                        evidence += violated
                        evidence += "Instance Minecraft: $instanceMinecraftVersion"
                        configFindings += CrashFinding(
                            cause = CrashCause.RENDERER_INCOMPATIBLE,
                            subject = label ?: "renderer",
                            evidence = evidence,
                            fix = CrashFix.None,
                        )
                    }
                }

                val javaMajor = instanceConfig.javaMajorVersion
                if (javaMajor != null && javaMajor > 0) {
                    val requiredMin = requiredJavaMajor(instanceMinecraftVersion)
                    if (requiredMin != null && javaMajor < requiredMin) {
                        configFindings += CrashFinding(
                            cause = CrashCause.JAVA_VERSION_MISMATCH,
                            subject = "Java $javaMajor",
                            evidence = listOf(
                                "Instance Java: $javaMajor",
                                "Minecraft $instanceMinecraftVersion needs Java $requiredMin",
                            ),
                            fix = CrashFix.None,
                        )
                    } else if (
                        compareVersions(instanceMinecraftVersion, "1.13") < 0 &&
                        javaMajor >= 11
                    ) {
                        configFindings += CrashFinding(
                            cause = CrashCause.JAVA_VERSION_MISMATCH,
                            subject = "Java $javaMajor",
                            evidence = listOf(
                                "Instance Java: $javaMajor",
                                "Minecraft $instanceMinecraftVersion may not run on Java 11+",
                            ),
                            fix = CrashFix.None,
                        )
                    } else if (
                        compareVersions(instanceMinecraftVersion, "1.17") < 0 &&
                        javaMajor >= 17
                    ) {
                        configFindings += CrashFinding(
                            cause = CrashCause.JAVA_VERSION_MISMATCH,
                            subject = "Java $javaMajor",
                            evidence = listOf(
                                "Instance Java: $javaMajor",
                                "Minecraft $instanceMinecraftVersion may not run on Java 17+",
                            ),
                            fix = CrashFix.None,
                        )
                    }
                }
            }

            val mem = instanceConfig.memoryMb
            if (
                mem != null && mem < 1024 &&
                (instanceMinecraftVersion == null || compareVersions(instanceMinecraftVersion, "1.17") >= 0)
            ) {
                configFindings += CrashFinding(
                    cause = CrashCause.LOW_MEMORY_ALLOCATION,
                    subject = "Memory $mem MB",
                    evidence = listOf(
                        "Instance memory: $mem MB",
                        "Minecraft may need more memory",
                    ),
                    fix = CrashFix.None,
                )
            }

            if (instanceConfig.needsVulkan && instanceConfig.vulkanSupported == false) {
                val label = instanceConfig.rendererLabel?.takeIf { it.isNotBlank() }
                configFindings += CrashFinding(
                    cause = CrashCause.VULKAN_UNSUPPORTED,
                    subject = label ?: "Vulkan",
                    evidence = listOfNotNull(
                        label?.let { "Renderer: $it" },
                        "Instance requires a Vulkan backend",
                        "Device Vulkan check: unsupported",
                    ),
                    fix = CrashFix.None,
                )
            }
        }

        return duplicates + mismatches + configFindings
    }

    fun requiredJavaMajor(minecraftVersion: String?): Int? =
        minecraftVersion?.let {
            when {
                compareVersions(it, "1.20.5") >= 0 -> 21
                compareVersions(it, "1.18") >= 0 -> 17
                compareVersions(it, "1.17") >= 0 -> 16
                compareVersions(it, "1.13") >= 0 -> 8
                else -> 8
            }
        }

    private fun matchRule(rule: Rule, line: String): String? {
        for (marker in rule.markers) {
            if (line.contains(marker)) return marker
        }
        val lower = line.lowercase()
        if (rule.lowercaseAll.isNotEmpty()) {
            if (rule.lowercaseAll.all { it in lower } &&
                (rule.lowercaseAny.isEmpty() || rule.lowercaseAny.any { it in lower })
            ) {
                return rule.lowercaseAll.first()
            }
            return null
        }
        if (rule.lowercaseAny.isNotEmpty()) {
            return rule.lowercaseAny.firstOrNull { it in lower }
        }
        return null
    }

    private fun compatibleLoader(instance: String, supported: List<String>): Boolean {
        if (supported.any { it == instance }) return true
        if (instance in FABRIC_FAMILY && supported.any { it in FABRIC_FAMILY }) return true
        if (instance == "Quilt" && "Fabric" in supported) return true
        if (instance == "NeoForge" && "Forge" in supported) return true
        return false
    }

    private fun satisfies(spec: String, version: String): Boolean {
        val trimmed = spec.trim()
        if (trimmed.isEmpty() || trimmed == "*") return true
        return trimmed.split("||").any { satisfiesAlternative(it.trim(), version) }
    }

    private fun satisfiesAlternative(alt: String, version: String): Boolean {
        if (alt.isEmpty() || alt == "*") return true
        if ((alt.startsWith("[") || alt.startsWith("(")) && alt.contains(",")) {
            val lowerInclusive = alt.startsWith("[")
            val lowerBound = alt.substring(1).substringBefore(",").trim()
            val upperRest = alt.substringAfter(",").trim()
            val upperInclusive = upperRest.endsWith("]")
            val upperBound = upperRest.removeSuffix("]").removeSuffix(")").trim()
            if (lowerBound.isNotEmpty()) {
                val cmp = compareVersions(version, lowerBound)
                if (lowerInclusive && cmp < 0) return false
                if (!lowerInclusive && cmp <= 0) return false
            }
            if (upperBound.isNotEmpty()) {
                val cmp = compareVersions(version, upperBound)
                if (upperInclusive && cmp > 0) return false
                if (!upperInclusive && cmp >= 0) return false
            }
            return true
        }
        val tokens = alt.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return true
        return tokens.all { satisfiesToken(it, version) }
    }

    private fun satisfiesToken(token: String, version: String): Boolean {
        if (token == "*") return true
        if (token.startsWith("~")) {
            val base = token.substring(1).trim()
            if (!isVersionLike(base)) return true
            if (compareVersions(version, base) < 0) return false
            return compareVersions(version, bumpMinor(base)) < 0
        }
        if (token.startsWith("^")) {
            val base = token.substring(1).trim()
            if (!isVersionLike(base)) return true
            val major = parseSegments(base).firstOrNull() ?: 0
            if (compareVersions(version, base) < 0) return false
            return compareVersions(version, "${major + 1}.0.0") < 0
        }
        val operators = listOf(">=", "<=", "==", ">", "<", "=")
        for (op in operators) {
            if (!token.startsWith(op)) continue
            val target = token.removePrefix(op).trim()
            if (!isVersionLike(target)) return true
            val cmp = compareVersions(version, target)
            return when (op) {
                ">=" -> cmp >= 0
                "<=" -> cmp <= 0
                "==", "=" -> cmp == 0
                ">" -> cmp > 0
                "<" -> cmp < 0
                else -> true
            }
        }
        if (!isVersionLike(token)) return true
        return compareVersions(version, token) >= 0
    }

    private fun isVersionLike(value: String): Boolean =
        value.isNotEmpty() && value[0].isDigit()

    private fun parseSegments(version: String): List<Int> =
        version.trim().split(".").map { seg ->
            val digits = seg.takeWhile { it.isDigit() }
            digits.toIntOrNull() ?: 0
        }

    private fun compareVersions(a: String, b: String): Int {
        val sa = parseSegments(a)
        val sb = parseSegments(b)
        val count = maxOf(sa.size, sb.size)
        for (i in 0 until count) {
            val x = sa.getOrElse(i) { 0 }
            val y = sb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun bumpMinor(base: String): String {
        val segs = parseSegments(base)
        return when {
            segs.isEmpty() -> "0.0.0"
            segs.size == 1 -> "${segs[0] + 1}.0.0"
            else -> "${segs[0]}.${segs[1] + 1}.0"
        }
    }

    private fun findModInLine(line: String, mods: List<ModSummary>): ModSummary? =
        mods.firstOrNull { it.id.isNotBlank() && line.contains(it.id) }
}
