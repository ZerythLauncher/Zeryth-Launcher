package android.zeryth.launcher.game.crashdoctor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashDoctorAnalyserTest {
    private fun mod(
        id: String,
        filePath: String = "/mods/$id.jar",
        enabled: Boolean = true,
    ) = ModSummary(
        id = id,
        name = id,
        version = "1.0.0",
        loaderLabel = "Fabric",
        filePath = filePath,
        enabled = enabled,
    )

    @Test
    fun mixinFailureLogProducesMixinFailureFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("[main/ERROR] Mixin apply failed for some mixin"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.MIXIN_FAILURE }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun noSuchMethodLogProducesNoSuchMethodFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("java.lang.NoSuchMethodError: some.pkg.Class.method()V"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.NO_SUCH_METHOD }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals("NoSuchMethodError", finding.subject)
    }

    @Test
    fun noClassDefFoundLogProducesNoClassDefFoundFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("java.lang.NoClassDefFoundError: some/pkg/Missing"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.NO_CLASS_DEF_FOUND }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals("NoClassDefFoundError", finding.subject)
    }

    @Test
    fun missingDependencyLogProducesMissingDependencyFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("[Fabric] Mod 'foo' (foo) 1.0 requires mod 'bar' which is missing!"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.MISSING_DEPENDENCY }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun wrongJavaVersionLogProducesWrongJavaVersionFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("java.lang.UnsupportedClassVersionError: net/fabricmc/loader/Foo"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.WRONG_JAVA_VERSION }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun outOfMemoryLogProducesOutOfMemoryFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("java.lang.OutOfMemoryError: Java heap space"),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.OUT_OF_MEMORY }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun duplicateEnabledModIdProducesDuplicateFinding() {
        val findings = JavaLogAnalyser.analyseInventory(
            listOf(
                mod("sodium", "/mods/sodium-1.jar"),
                mod("lithium", "/mods/lithium.jar"),
                mod("sodium", "/mods/sodium-2.jar"),
            ),
        )

        val duplicate = findings.single { it.cause == CrashCause.DUPLICATE_MOD_ID }
        assertEquals("sodium", duplicate.subject)
        assertEquals(listOf("/mods/sodium-1.jar", "/mods/sodium-2.jar"), duplicate.evidence)
        assertEquals(CrashFix.DisableMod("sodium"), duplicate.fix)
    }

    @Test
    fun mixinFailureNamingInstalledModYieldsDisableModFix() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("Mixin apply failed flywheel"),
            mods = listOf(mod("flywheel")),
        )

        val finding = findings.single { it.cause == CrashCause.MIXIN_FAILURE }
        assertEquals("flywheel", finding.subject)
        assertEquals(CrashFix.DisableMod("flywheel"), finding.fix)
        assertTrue(finding.evidence.size == 1)
    }

    @Test
    fun noSuchMethodNamingInstalledModYieldsDisableModFix() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("java.lang.NoSuchMethodError: flywheel.Foo.bar()V"),
            mods = listOf(mod("flywheel")),
        )

        val finding = findings.single { it.cause == CrashCause.NO_SUCH_METHOD }
        assertEquals("flywheel", finding.subject)
        assertEquals(CrashFix.DisableMod("flywheel"), finding.fix)
    }

    @Test
    fun duplicateWithOneDisabledCopyProducesNoDuplicateFinding() {
        val findings = JavaLogAnalyser.analyseInventory(
            listOf(
                mod("sodium", "/mods/sodium.jar", enabled = true),
                mod("sodium", "/mods/sodium.jar.disabled", enabled = false),
            ),
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun analyseWithEmptyModsProducesLogOnlyFindings() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("Mixin apply failed flywheel"),
            mods = emptyList(),
        )

        assertEquals(1, findings.size)
        assertEquals(CrashCause.MIXIN_FAILURE, findings.single().cause)
        assertEquals(CrashFix.None, findings.single().fix)
        assertEquals("Mixin apply failed", findings.single().subject)
        assertTrue(findings.none { it.cause == CrashCause.DUPLICATE_MOD_ID })
    }

    @Test
    fun cleanLogAndCleanModsYieldEmptyFindings() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO] Loading Minecraft 1.21.1",
                "[main/INFO] Done loading mods",
            ),
            mods = listOf(mod("sodium"), mod("lithium")),
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun repeatedErrorForSameModIsDedupedAndEvidenceCapped() {
        val findings = JavaLogAnalyser.analyse(
            lines = List(5) { "Mixin apply failed flywheel" },
            mods = listOf(mod("flywheel")),
        )

        val mixinFindings = findings.filter { it.cause == CrashCause.MIXIN_FAILURE }
        assertEquals(1, mixinFindings.size)
        assertTrue(mixinFindings.single().evidence.size <= 3)
        assertEquals(3, mixinFindings.single().evidence.size)
        assertEquals(CrashFix.DisableMod("flywheel"), mixinFindings.single().fix)
    }
}
