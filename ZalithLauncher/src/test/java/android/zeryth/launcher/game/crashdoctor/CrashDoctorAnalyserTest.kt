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

    private fun modWith(
        id: String = "somemod",
        loaderLabel: String = "Fabric",
        minecraftDepends: String? = null,
        supportedLoaders: List<String> = emptyList(),
        enabled: Boolean = true,
    ) = ModSummary(
        id = id,
        name = id,
        version = "1.0.0",
        loaderLabel = loaderLabel,
        filePath = "/mods/$id.jar",
        enabled = enabled,
        minecraftDepends = minecraftDepends,
        supportedLoaders = supportedLoaders,
    )

    @Test
    fun tildeMinecraftDependsBelowRangeProducesWrongMinecraftVersionFinding() {
        val findings = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "~1.21")),
            instanceMinecraftVersion = "1.20.1",
        )

        val finding = findings.single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }
        assertEquals("somemod", finding.subject)
        assertEquals(CrashFix.DisableMod("somemod"), finding.fix)
        assertEquals(
            listOf("/mods/somemod.jar", "Requires Minecraft: ~1.21", "Instance Minecraft: 1.20.1"),
            finding.evidence,
        )
    }

    @Test
    fun tildeMinecraftDependsWithinRangeProducesNoFinding() {
        val findings = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "~1.21")),
            instanceMinecraftVersion = "1.21.3",
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun bracketRangeMinecraftDependsBlocksUpperBoundExclusive() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "[1.20.1,1.21)")),
            instanceMinecraftVersion = "1.21",
        ).single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }

        assertEquals("somemod", finding.subject)

        val ok = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "[1.20.1,1.21)")),
            instanceMinecraftVersion = "1.20.4",
        )
        assertTrue(ok.isEmpty())
    }

    @Test
    fun greaterOrEqualMinecraftDependsRejectsOlderInstanceAndAcceptsNewer() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = ">=1.21")),
            instanceMinecraftVersion = "1.20.1",
        ).single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }
        assertEquals(CrashFix.DisableMod("somemod"), finding.fix)

        val ok = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = ">=1.21")),
            instanceMinecraftVersion = "1.21.1",
        )
        assertTrue(ok.isEmpty())
    }

    @Test
    fun wildcardMinecraftDependsNeverFlags() {
        val findings = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "*")),
            instanceMinecraftVersion = "1.20.1",
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun bareMinecraftDependsActsAsMinimumVersion() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "1.21")),
            instanceMinecraftVersion = "1.20.1",
        ).single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }
        assertEquals("somemod", finding.subject)

        val ok = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "1.21")),
            instanceMinecraftVersion = "1.21.1",
        )
        assertTrue(ok.isEmpty())
    }

    @Test
    fun caretMinecraftDependsHasMajorUpperBound() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "^1.21")),
            instanceMinecraftVersion = "1.20.5",
        ).single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }
        assertEquals("somemod", finding.subject)

        val ok = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(minecraftDepends = "^1.21")),
            instanceMinecraftVersion = "1.22.1",
        )
        assertTrue(ok.isEmpty())
    }

    @Test
    fun minecraftMismatchSkippedWithoutInstanceVersionNullDependsOrWhenDisabled() {
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(minecraftDepends = "~1.21")),
                instanceMinecraftVersion = null,
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(minecraftDepends = null)),
                instanceMinecraftVersion = "1.20.1",
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(minecraftDepends = "~1.21", enabled = false)),
                instanceMinecraftVersion = "1.20.1",
            ).isEmpty(),
        )
    }

    @Test
    fun fabricModOnForgeProducesWrongModLoaderFinding() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(supportedLoaders = listOf("Fabric"))),
            instanceLoaderLabel = "Forge",
        ).single { it.cause == CrashCause.WRONG_MOD_LOADER }
        assertEquals("somemod", finding.subject)
        assertEquals(CrashFix.DisableMod("somemod"), finding.fix)
        assertEquals(
            listOf("/mods/somemod.jar", "Built for loader: Fabric", "Instance loader: Forge"),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(supportedLoaders = listOf("Fabric"))),
                instanceLoaderLabel = "Fabric",
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(supportedLoaders = listOf("Fabric"))),
                instanceLoaderLabel = "Quilt",
            ).isEmpty(),
        )
    }

    @Test
    fun quiltOnlyModOnFabricProducesWrongModLoaderFinding() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(loaderLabel = "Quilt", supportedLoaders = emptyList())),
            instanceLoaderLabel = "Fabric",
        ).single { it.cause == CrashCause.WRONG_MOD_LOADER }
        assertEquals("somemod", finding.subject)
    }

    @Test
    fun neoForgeAndForgeCompatibilityIsOneWay() {
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(loaderLabel = "Forge")),
                instanceLoaderLabel = "NeoForge",
            ).isEmpty(),
        )

        val finding = JavaLogAnalyser.analyseInventory(
            mods = listOf(modWith(loaderLabel = "NeoForge")),
            instanceLoaderLabel = "Forge",
        ).single { it.cause == CrashCause.WRONG_MOD_LOADER }
        assertEquals("somemod", finding.subject)
    }

    @Test
    fun hybridSupportedLoadersOverridesSingleLoaderLabel() {
        val findings = JavaLogAnalyser.analyseInventory(
            mods = listOf(
                modWith(
                    loaderLabel = "Fabric",
                    supportedLoaders = listOf("Fabric", "Forge"),
                ),
            ),
            instanceLoaderLabel = "Forge",
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun loaderMismatchSkippedForBlankLabelNullInstanceOrOptiFineMod() {
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(loaderLabel = "")),
                instanceLoaderLabel = "Fabric",
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(loaderLabel = "Fabric")),
                instanceLoaderLabel = null,
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = listOf(modWith(loaderLabel = "OptiFine")),
                instanceLoaderLabel = "Forge",
            ).isEmpty(),
        )
    }

    @Test
    fun incompatibleMinecraftLogNamingInstalledModYieldsDisableModFix() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "- Mod 'somemod' (Some Mod) requires version 1.21+ of minecraft which is incompatible!",
            ),
            mods = listOf(mod("somemod")),
        )

        val finding = findings.single { it.cause == CrashCause.WRONG_MINECRAFT_VERSION }
        assertEquals("somemod", finding.subject)
        assertEquals(CrashFix.DisableMod("somemod"), finding.fix)
    }

    @Test
    fun missingModsTomlLogNamingInstalledModYieldsDisableModFix() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf("Mod file /x/somemod-1.0-fabric.jar is missing mods.toml in META-INF"),
            mods = listOf(mod("somemod")),
        )

        val finding = findings.single { it.cause == CrashCause.WRONG_MOD_LOADER }
        assertEquals("somemod", finding.subject)
        assertEquals(CrashFix.DisableMod("somemod"), finding.fix)
    }
}
