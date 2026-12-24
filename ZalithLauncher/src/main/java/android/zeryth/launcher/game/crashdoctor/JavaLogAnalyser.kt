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

    private val MISSING_DEPENDENCY_MARKERS = listOf(
        "requires mod",
        "Missing or unsupported mandatory dependencies",
    )

    private val WRONG_JAVA_VERSION_MARKERS = listOf(
        "UnsupportedClassVersionError",
        "class file version",
    )

    private val OUT_OF_MEMORY_MARKERS = listOf("OutOfMemoryError")

    private class Rule(
        val cause: CrashCause,
        val markers: List<String>,
        val attachMod: Boolean,
    )

    private val RULES = listOf(
        Rule(CrashCause.MIXIN_FAILURE, MIXIN_MARKERS, attachMod = true),
        Rule(CrashCause.NO_SUCH_METHOD, NO_SUCH_METHOD_MARKERS, attachMod = true),
        Rule(CrashCause.NO_CLASS_DEF_FOUND, NO_CLASS_DEF_FOUND_MARKERS, attachMod = true),
        Rule(CrashCause.MISSING_DEPENDENCY, MISSING_DEPENDENCY_MARKERS, attachMod = false),
        Rule(CrashCause.WRONG_JAVA_VERSION, WRONG_JAVA_VERSION_MARKERS, attachMod = false),
        Rule(CrashCause.OUT_OF_MEMORY, OUT_OF_MEMORY_MARKERS, attachMod = false),
    )

    private data class FindingBuilder(
        val cause: CrashCause,
        var subject: String,
        var fix: CrashFix,
        val evidence: MutableList<String>,
    )

    private data class Key(val cause: CrashCause, val subject: String)

    fun analyse(lines: List<String>, mods: List<ModSummary>): List<CrashFinding> {
        val findings = LinkedHashMap<Key, FindingBuilder>()

        for (line in lines) {
            for (rule in RULES) {
                val marker = rule.markers.firstOrNull { line.contains(it) } ?: continue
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
        return result + analyseInventory(mods)
    }

    fun analyseInventory(mods: List<ModSummary>): List<CrashFinding> {
        val enabledById = LinkedHashMap<String, MutableList<ModSummary>>()
        for (mod in mods) {
            if (!mod.enabled) continue
            if (mod.id.isBlank()) continue
            enabledById.getOrPut(mod.id) { mutableListOf() }.add(mod)
        }
        return enabledById
            .filterValues { it.size >= 2 }
            .map { (id, copies) ->
                CrashFinding(
                    cause = CrashCause.DUPLICATE_MOD_ID,
                    subject = id,
                    evidence = copies.map { it.filePath },
                    fix = CrashFix.DisableMod(id),
                )
            }
    }

    private fun findModInLine(line: String, mods: List<ModSummary>): ModSummary? =
        mods.firstOrNull { it.id.isNotBlank() && line.contains(it.id) }
}
