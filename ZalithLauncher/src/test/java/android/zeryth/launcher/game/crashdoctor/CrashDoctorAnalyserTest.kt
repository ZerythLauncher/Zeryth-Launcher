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

    private fun config(
        rendererLabel: String? = null,
        rendererMinMinecraft: String? = null,
        rendererMaxMinecraft: String? = null,
        javaMajorVersion: Int? = null,
        memoryMb: Int? = null,
        vulkanSupported: Boolean? = null,
        needsVulkan: Boolean = false,
    ) = InstanceConfig(
        rendererLabel = rendererLabel,
        rendererMinMinecraft = rendererMinMinecraft,
        rendererMaxMinecraft = rendererMaxMinecraft,
        javaMajorVersion = javaMajorVersion,
        memoryMb = memoryMb,
        vulkanSupported = vulkanSupported,
        needsVulkan = needsVulkan,
    )

    @Test
    fun rendererAboveMaxMinecraftProducesRendererIncompatibleFinding() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.22",
            instanceConfig = config(rendererLabel = "GL4ES", rendererMaxMinecraft = "1.21.4"),
        ).single { it.cause == CrashCause.RENDERER_INCOMPATIBLE }
        assertEquals("GL4ES", finding.subject)
        assertEquals(CrashFix.None, finding.fix)
        assertEquals(
            listOf(
                "Renderer: GL4ES",
                "Supports Minecraft <= 1.21.4",
                "Instance Minecraft: 1.22",
            ),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(rendererLabel = "GL4ES", rendererMaxMinecraft = "1.21.4"),
            ).isEmpty(),
        )
    }

    @Test
    fun rendererBelowMinMinecraftProducesRendererIncompatibleFinding() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.16.5",
            instanceConfig = config(rendererLabel = "Vulkan", rendererMinMinecraft = "1.18"),
        ).single { it.cause == CrashCause.RENDERER_INCOMPATIBLE }
        assertEquals("Vulkan", finding.subject)
        assertEquals(
            listOf(
                "Renderer: Vulkan",
                "Supports Minecraft >= 1.18",
                "Instance Minecraft: 1.16.5",
            ),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.20.1",
                instanceConfig = config(rendererLabel = "Vulkan", rendererMinMinecraft = "1.18"),
            ).isEmpty(),
        )
    }

    @Test
    fun rendererWithoutBoundsOrConfigOrInstanceVersionProducesNoFinding() {
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.22",
                instanceConfig = null,
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.22",
                instanceConfig = config(rendererLabel = "GL4ES"),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = null,
                instanceConfig = config(rendererLabel = "GL4ES", rendererMaxMinecraft = "1.21.4"),
            ).isEmpty(),
        )
    }

    @Test
    fun javaVersionMismatchOnNewerMinecraftRequiresMinimumJava() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.21.1",
            instanceConfig = config(javaMajorVersion = 17),
        ).single { it.cause == CrashCause.JAVA_VERSION_MISMATCH }
        assertEquals("Java 17", finding.subject)
        assertEquals(CrashFix.None, finding.fix)
        assertEquals(
            listOf("Instance Java: 17", "Minecraft 1.21.1 needs Java 21"),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(javaMajorVersion = 21),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.20.1",
                instanceConfig = config(javaMajorVersion = 21),
            ).isEmpty(),
        )
    }

    @Test
    fun javaVersionMismatchOnOlderMinecraftRejectsTooNewJava() {
        val upper17 = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.16.5",
            instanceConfig = config(javaMajorVersion = 21),
        ).single { it.cause == CrashCause.JAVA_VERSION_MISMATCH }
        assertEquals("Java 21", upper17.subject)
        assertTrue(upper17.evidence.any { it.contains("Java 17+") })

        val upper17On17 = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.16.5",
            instanceConfig = config(javaMajorVersion = 17),
        ).single { it.cause == CrashCause.JAVA_VERSION_MISMATCH }
        assertEquals("Java 17", upper17On17.subject)

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.16.5",
                instanceConfig = config(javaMajorVersion = 8),
            ).isEmpty(),
        )
    }

    @Test
    fun javaVersionMismatchOnLegacyMinecraftUsesUpper13AndEmitsOneFinding() {
        val findings = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.12.2",
            instanceConfig = config(javaMajorVersion = 17),
        )
        val javaFindings = findings.filter { it.cause == CrashCause.JAVA_VERSION_MISMATCH }
        assertEquals(1, javaFindings.size)
        assertTrue(javaFindings.single().evidence.any { it.contains("Java 11+") })

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.12.2",
                instanceConfig = config(javaMajorVersion = 8),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = null,
                instanceConfig = config(javaMajorVersion = 8),
            ).isEmpty(),
        )
    }

    @Test
    fun requiredJavaMajorTableMatchesMojangBrackets() {
        assertEquals(21, JavaLogAnalyser.requiredJavaMajor("1.21.1"))
        assertEquals(17, JavaLogAnalyser.requiredJavaMajor("1.20.1"))
        assertEquals(16, JavaLogAnalyser.requiredJavaMajor("1.17.1"))
        assertEquals(8, JavaLogAnalyser.requiredJavaMajor("1.16.5"))
        assertEquals(null, JavaLogAnalyser.requiredJavaMajor(null))
    }

    @Test
    fun lowMemoryAllocationFlagsModernMinecraftButNotLegacy() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.21.1",
            instanceConfig = config(memoryMb = 512),
        ).single { it.cause == CrashCause.LOW_MEMORY_ALLOCATION }
        assertEquals("Memory 512 MB", finding.subject)
        assertEquals(CrashFix.None, finding.fix)
        assertEquals(
            listOf("Instance memory: 512 MB", "Minecraft may need more memory"),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.12.2",
                instanceConfig = config(memoryMb = 512),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(memoryMb = 4096),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyse(
                lines = emptyList(),
                mods = emptyList(),
                instanceConfig = config(memoryMb = 512),
            ).any { it.cause == CrashCause.LOW_MEMORY_ALLOCATION },
        )
    }

    @Test
    fun vulkanInstanceOnUnsupportedDeviceProducesVulkanUnsupportedFinding() {
        val finding = JavaLogAnalyser.analyseInventory(
            mods = emptyList(),
            instanceMinecraftVersion = "1.21.1",
            instanceConfig = config(
                rendererLabel = "LTW",
                needsVulkan = true,
                vulkanSupported = false,
            ),
        ).single { it.cause == CrashCause.VULKAN_UNSUPPORTED }
        assertEquals("LTW", finding.subject)
        assertEquals(CrashFix.None, finding.fix)
        assertEquals(
            listOf(
                "Renderer: LTW",
                "Instance requires a Vulkan backend",
                "Device Vulkan check: unsupported",
            ),
            finding.evidence,
        )

        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(needsVulkan = true, vulkanSupported = true),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(needsVulkan = false, vulkanSupported = false),
            ).isEmpty(),
        )
        assertTrue(
            JavaLogAnalyser.analyseInventory(
                mods = emptyList(),
                instanceMinecraftVersion = "1.21.1",
                instanceConfig = config(needsVulkan = true, vulkanSupported = null),
            ).isEmpty(),
        )
    }

    @Test
    fun glfwErrorLogProducesRendererFailureFinding() {
        val finding = JavaLogAnalyser.analyse(
            lines = listOf("[Render thread/ERROR]: org.lwjgl.glfw.GLFWError: GLX: Failed to create window"),
            mods = listOf(mod("sodium")),
        ).single { it.cause == CrashCause.RENDERER_FAILURE }
        assertTrue(finding.evidence.isNotEmpty())
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun invalidJvmArgumentsLogProducesInvalidJvmArgumentsFinding() {
        val unrecognized = JavaLogAnalyser.analyse(
            lines = listOf("Unrecognized option: --illegal-access=permit"),
            mods = emptyList(),
        ).single { it.cause == CrashCause.INVALID_JVM_ARGUMENTS }
        assertTrue(unrecognized.evidence.isNotEmpty())
        assertEquals(CrashFix.None, unrecognized.fix)

        val vmInit = JavaLogAnalyser.analyse(
            lines = listOf("Error occurred during initialization of VM"),
            mods = emptyList(),
        ).single { it.cause == CrashCause.INVALID_JVM_ARGUMENTS }
        assertTrue(vmInit.evidence.isNotEmpty())
    }

    @Test
    fun stackTraceOnlyLogProducesUnknownCrashFallbackFinding() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO]: Loading Minecraft 1.21.1",
                "java.lang.NullPointerException: Cannot invoke \"Object.toString()\"",
                "\tat com.example.somemod.Mod.onInit(Mod.java:42)",
                "\tat net.minecraft.client.Main.main(Main.java:1)",
            ),
            mods = emptyList(),
        )

        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals(CrashCause.UNKNOWN_CRASH, finding.cause)
        assertEquals("NullPointerException", finding.subject)
        assertTrue(finding.evidence.first().contains("NullPointerException"))
        assertTrue(finding.evidence.any { it.trim().startsWith("at ") })
        assertEquals(CrashFix.None, finding.fix)
    }

    @Test
    fun lastExceptionCandidateWinsForUnknownCrashFallback() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "Exception in thread \"Render thread\" java.lang.IllegalStateException: boom",
                "\tat com.example.Foo.bar(Foo.java:1)",
                "Caused by: java.util.concurrent.ExecutionException: broken",
                "\tat com.example.Baz.qux(Baz.java:2)",
            ),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.UNKNOWN_CRASH }
        assertEquals("ExecutionException", finding.subject)
        assertTrue(finding.evidence.first().contains("broken"))
        assertTrue(finding.evidence.any { it.trim().startsWith("at ") })
    }

    @Test
    fun benignLogProducesNoFindingsWithFallback() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO]: Loading properties",
                "[main/INFO]: Done",
            ),
            mods = emptyList(),
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun knownRuleSuppressesUnknownCrashFallback() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO]: Loading Minecraft 1.21.1",
                "java.lang.OutOfMemoryError: Java heap space",
                "\tat net.minecraft.client.Main.main(Main.java:1)",
            ),
            mods = emptyList(),
        )

        assertTrue(findings.any { it.cause == CrashCause.OUT_OF_MEMORY })
        assertTrue(findings.none { it.cause == CrashCause.UNKNOWN_CRASH })
    }

    @Test
    fun inventoryFindingSuppressesUnknownCrashFallback() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO]: Loading Minecraft 1.21.1",
                "java.lang.NullPointerException: something unknown",
                "\tat com.example.somemod.Mod.onInit(Mod.java:42)",
            ),
            mods = listOf(
                mod("sodium", "/mods/sodium-1.jar"),
                mod("sodium", "/mods/sodium-2.jar"),
            ),
        )

        assertTrue(findings.any { it.cause == CrashCause.DUPLICATE_MOD_ID })
        assertTrue(findings.none { it.cause == CrashCause.UNKNOWN_CRASH })
    }

    @Test
    fun fatalLogLineProducesUnknownCrashWithGenericSubject() {
        val findings = JavaLogAnalyser.analyse(
            lines = listOf(
                "[main/INFO]: Starting game",
                "[Render thread/FATAL]: Failed to start the game",
            ),
            mods = emptyList(),
        )

        val finding = findings.single { it.cause == CrashCause.UNKNOWN_CRASH }
        assertEquals("Unknown crash", finding.subject)
        assertTrue(finding.evidence.any { it.contains("/FATAL]") && it.contains("Failed to start the game") })
        assertEquals(CrashFix.None, finding.fix)
    }
}
