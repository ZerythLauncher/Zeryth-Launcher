package android.zeryth.launcher.game.crashdoctor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashDoctorFixPlannerTest {
    private fun finding(cause: CrashCause) = CrashFinding(
        cause = cause,
        subject = cause.name,
        evidence = listOf("evidence"),
        fix = CrashFix.None,
    )

    private fun runtime(
        name: String,
        javaVersion: Int,
        compatible: Boolean = true,
    ) = RuntimeSnapshot(
        name = name,
        javaVersion = javaVersion,
        isCompatible = compatible,
    )

    private fun renderer(
        id: String,
        label: String = id,
        min: String? = null,
        max: String? = null,
    ) = RendererSnapshot(
        id = id,
        label = label,
        minMcVersion = min,
        maxMcVersion = max,
    )

    private fun plan(
        findings: List<CrashFinding> = emptyList(),
        instanceConfig: InstanceConfig = InstanceConfig(),
        mcVersion: String? = "1.21",
        config: ConfigSnapshot = ConfigSnapshot(),
        effectiveJava: String = "Internal-17",
        effectiveRenderer: String = "current",
        runtimes: List<RuntimeSnapshot> = emptyList(),
        renderers: List<RendererSnapshot> = emptyList(),
        globals: ConfigGlobals = ConfigGlobals("Internal-17", 512, "current", "Current"),
        deviceCapMb: Int = 4096,
    ) = CrashDoctorFixPlanner.plan(
        findings = findings,
        instanceConfig = instanceConfig,
        mcVersion = mcVersion,
        config = config,
        effectiveJavaRuntimeName = effectiveJava,
        effectiveRendererId = effectiveRenderer,
        runtimes = runtimes,
        renderers = renderers,
        globals = globals,
        deviceCapMb = deviceCapMb,
    )

    // ---- Java runtime selection ----

    @Test
    fun javaSelectsExactMatchingRuntime() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.21",
            effectiveJava = "Internal-17",
            runtimes = listOf(
                runtime("j17", 17),
                runtime("j21", 21),
                runtime("j25", 25),
            ),
        )
        val fix = fixes.single() as ConfigFix.SetJavaRuntime
        assertEquals("j21", fix.runtimeName)
    }

    @Test
    fun javaSelectsNearestAboveTarget() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.17.1",
            effectiveJava = "Internal-8",
            runtimes = listOf(
                runtime("j8", 8),
                runtime("j21", 21),
            ),
        )
        val fix = fixes.single() as ConfigFix.SetJavaRuntime
        assertEquals("j21", fix.runtimeName)
    }

    @Test
    fun javaReturnsNullWhenOnlyIncompatibleRuntimeMatches() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.21",
            effectiveJava = "Internal-17",
            runtimes = listOf(runtime("j21", 21, compatible = false)),
        )
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun javaReturnsNullWhenOnlyLowerJavaVersionAvailable() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.21",
            effectiveJava = "Internal-17",
            runtimes = listOf(runtime("j17", 17)),
        )
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun javaSkipsWhenAlreadyCorrect() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.21",
            effectiveJava = "j21",
            runtimes = listOf(runtime("j21", 21)),
        )
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun javaUsesFollowGlobalPreviousWhenConfigBlank() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            mcVersion = "1.21",
            config = ConfigSnapshot(javaRuntime = "", renderer = "", ramAllocation = -1),
            effectiveJava = "Internal-17",
            runtimes = listOf(runtime("j21", 21)),
            globals = ConfigGlobals("Internal-17", 512, "current", "Current"),
        )
        val fix = fixes.single() as ConfigFix.SetJavaRuntime
        assertEquals("", fix.previousConfigValue)
        assertEquals("Internal-17", fix.previousEffectiveName)
    }

    // ---- Memory allocation ----

    @Test
    fun memoryRaisesLowAllocationTo2048() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.LOW_MEMORY_ALLOCATION)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            deviceCapMb = 4096,
        )
        val fix = fixes.single() as ConfigFix.RaiseMemory
        assertEquals(2048, fix.memoryMb)
        assertEquals(512, fix.previousEffectiveMb)
    }

    @Test
    fun memoryKeepsHigherExistingValue() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.LOW_MEMORY_ALLOCATION)),
            instanceConfig = InstanceConfig(memoryMb = 3000),
            config = ConfigSnapshot(ramAllocation = 3000),
            deviceCapMb = 4096,
        )
        val fix = fixes.single() as ConfigFix.RaiseMemory
        assertEquals(3000, fix.memoryMb)
        assertEquals(3000, fix.previousRamAllocation)
    }

    @Test
    fun memoryClampsToDeviceCap() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.LOW_MEMORY_ALLOCATION)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            deviceCapMb = 1024,
        )
        val fix = fixes.single() as ConfigFix.RaiseMemory
        assertEquals(1024, fix.memoryMb)
    }

    @Test
    fun memorySkipsWhenCapBelow1024() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.LOW_MEMORY_ALLOCATION)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            deviceCapMb = 768,
        )
        assertTrue(fixes.isEmpty())
    }

    // ---- Renderer selection ----

    @Test
    fun rendererSelectsFirstCompatibleInRegistryOrder() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            mcVersion = "1.21.4",
            effectiveRenderer = "current",
            renderers = listOf(
                renderer("current", "Current"),
                renderer("first", "First", min = "1.20.5", max = "26.3-snapshot-3"),
                renderer("second", "Second"),
            ),
        )
        val fix = fixes.single() as ConfigFix.ChangeRenderer
        assertEquals("first", fix.rendererId)
        assertEquals("First", fix.targetLabel)
    }

    @Test
    fun rendererSkipsOutOfRangeCandidates() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            mcVersion = "1.21.4",
            effectiveRenderer = "current",
            renderers = listOf(
                renderer("tooOld", "Too Old", max = "1.20.4"),
                renderer("tooNew", "Too New", min = "1.22"),
                renderer("good", "Good", min = "1.21", max = "1.21.4"),
            ),
        )
        val fix = fixes.single() as ConfigFix.ChangeRenderer
        assertEquals("good", fix.rendererId)
    }

    @Test
    fun rendererExcludesCurrentRenderer() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            mcVersion = "1.21.4",
            effectiveRenderer = "current",
            renderers = listOf(
                renderer("current", "Current"),
                renderer("alt", "Alternative"),
            ),
        )
        val fix = fixes.single() as ConfigFix.ChangeRenderer
        assertEquals("alt", fix.rendererId)
    }

    @Test
    fun rendererReturnsNullWhenNoCandidateCompatible() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            mcVersion = "1.21.4",
            effectiveRenderer = "current",
            renderers = listOf(
                renderer("current", "Current"),
                renderer("tooOld", "Too Old", max = "1.20.4"),
            ),
        )
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun rendererUsesUnboundedWhenBoundsNull() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            mcVersion = "1.21.4",
            effectiveRenderer = "current",
            renderers = listOf(renderer("unbounded", "Unbounded")),
        )
        assertEquals("unbounded", (fixes.single() as ConfigFix.ChangeRenderer).rendererId)
    }

    // ---- Fix selection from findings ----

    @Test
    fun eachCauseMapsToOnlyItsOwnFix() {
        val javaOnly = plan(
            findings = listOf(finding(CrashCause.JAVA_VERSION_MISMATCH)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(renderer("alt", "Alt")),
        )
        assertTrue(javaOnly.single() is ConfigFix.SetJavaRuntime)

        val memoryOnly = plan(
            findings = listOf(finding(CrashCause.LOW_MEMORY_ALLOCATION)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(renderer("alt", "Alt")),
        )
        assertTrue(memoryOnly.single() is ConfigFix.RaiseMemory)

        val rendererOnly = plan(
            findings = listOf(finding(CrashCause.RENDERER_INCOMPATIBLE)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(renderer("alt", "Alt")),
        )
        assertTrue(rendererOnly.single() is ConfigFix.ChangeRenderer)
    }

    @Test
    fun allApplicableCausesProduceAllFixes() {
        val fixes = plan(
            findings = listOf(
                finding(CrashCause.JAVA_VERSION_MISMATCH),
                finding(CrashCause.LOW_MEMORY_ALLOCATION),
                finding(CrashCause.RENDERER_INCOMPATIBLE),
            ),
            instanceConfig = InstanceConfig(memoryMb = 512, rendererLabel = "Current"),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(
                renderer("current", "Current"),
                renderer("alt", "Alt"),
            ),
            effectiveRenderer = "current",
        )
        assertEquals(3, fixes.size)
        assertTrue(fixes[0] is ConfigFix.SetJavaRuntime)
        assertTrue(fixes[1] is ConfigFix.RaiseMemory)
        assertTrue(fixes[2] is ConfigFix.ChangeRenderer)
    }

    @Test
    fun emptyFindingsProduceNoFixes() {
        val fixes = plan(
            findings = emptyList(),
            instanceConfig = InstanceConfig(memoryMb = 512),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(renderer("alt", "Alt")),
        )
        assertTrue(fixes.isEmpty())
    }

    @Test
    fun unrelatedFindingProducesNoConfigFix() {
        val fixes = plan(
            findings = listOf(finding(CrashCause.OUT_OF_MEMORY)),
            instanceConfig = InstanceConfig(memoryMb = 512),
            runtimes = listOf(runtime("j21", 21)),
            renderers = listOf(renderer("alt", "Alt")),
        )
        assertTrue(fixes.isEmpty())
    }
}
