package com.example.kazumispatial.p66caffa2.video

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Anime4kUpscaleTest {
    private fun upstreamShader(asset: String) = generateSequence(File(".").canonicalFile) { it.parentFile }
        .map { it.resolve("assets/$asset") }
        .first { it.isFile }
        .readText()

    private fun fragments(profile: Anime4kProfile) = Anime4kUpscale.fragmentPasses(profile, ::upstreamShader)
    private fun plan(
        profile: Anime4kProfile,
        source: Anime4kSize,
        destination: Anime4kSize = Anime4kSize(1920, 1080),
        allowSupplemental: Boolean = true,
    ) = Anime4kRenderGraph(fragments(profile), source, destination, Anime4kSize(8192, 8192), allowSupplemental)

    @Test
    fun matchesKazumiEfficiencyAndQualityLists() {
        val common = listOf("Anime4K_AutoDownscalePre_x2.glsl", "Anime4K_AutoDownscalePre_x4.glsl")
        assertEquals(
            listOf("Anime4K_Clamp_Highlights.glsl", "Anime4K_Restore_CNN_M.glsl", "Anime4K_Restore_CNN_S.glsl",
                "Anime4K_Upscale_CNN_x2_M.glsl") + common + "Anime4K_Upscale_CNN_x2_S.glsl",
            Anime4kProfile.Lightweight.shaderAssets.map { it.substringAfterLast('/') },
        )
        assertEquals(
            listOf("Anime4K_Clamp_Highlights.glsl", "Anime4K_Restore_CNN_VL.glsl", "Anime4K_Upscale_CNN_x2_VL.glsl") +
                common + "Anime4K_Upscale_CNN_x2_M.glsl",
            Anime4kProfile.HighQuality.shaderAssets.map { it.substringAfterLast('/') },
        )
    }

    @Test
    fun retainsUpstreamWeightsAndAppliesHighlightClampAfterMainHooks() {
        val coefficients = Regex("mat4\\([^)]*\\)|result \\+= vec4\\([^)]*\\);")
        for (profile in Anime4kProfile.entries) {
            val passes = fragments(profile)
            for (asset in profile.shaderAssets) {
                assertEquals(
                    coefficients.findAll(upstreamShader(asset)).map { it.value }.toList(),
                    passes.filter { it.asset == asset }.flatMap { pass -> coefficients.findAll(pass.glsl).map { it.value }.toList() },
                )
            }
            assertTrue(passes.first().glsl.contains("#define MAIN_texOff HOOKED_texOff"))
            assertTrue(passes.last().prekernel)
            assertTrue(passes.last().glsl.contains("float new_luma = min"))
            assertFalse(passes.dropLast(1).any { it.prekernel })
        }
    }

    @Test
    fun downscalesTwoTimesModelTo1920WhenThatIsThePlaybackViewport() {
        val model = plan(Anime4kProfile.Lightweight, Anime4kSize(1280, 720))
        val stages = model.passes.map { it.fragment.asset }.distinct()
        assertTrue(stages.any { it.endsWith("Restore_CNN_M.glsl") })
        assertTrue(stages.any { it.endsWith("Restore_CNN_S.glsl") })
        assertTrue(stages.any { it.endsWith("Upscale_CNN_x2_M.glsl") })
        assertTrue(stages.any { it.endsWith("AutoDownscalePre_x2.glsl") })
        assertFalse(stages.any { it.endsWith("Upscale_CNN_x2_S.glsl") })
        assertEquals(Anime4kSize(1920, 1080), model.targets[model.output].size)
    }

    @Test
    fun runsTheSecondaryModelOnlyWhenTheViewportAndMemoryBudgetCallForIt() {
        val input = Anime4kSize(640, 360)
        val primary = Anime4kProfile.HighQuality
        val complete = plan(primary, input)
        val capped = plan(primary, input, allowSupplemental = false)
        assertTrue(complete.passes.any { it.fragment.asset.endsWith("AutoDownscalePre_x4.glsl") })
        assertTrue(complete.passes.any { it.fragment.asset.endsWith("Upscale_CNN_x2_M.glsl") })
        assertFalse(capped.passes.any { it.fragment.asset.endsWith("Upscale_CNN_x2_M.glsl") })
        assertTrue(capped.passes.any { it.fragment.asset.endsWith("Upscale_CNN_x2_VL.glsl") })
        assertEquals(Anime4kSize(1920, 1080), complete.targets[complete.output].size)
        assertEquals(Anime4kSize(1280, 720), capped.targets[capped.output].size)
        assertTrue(capped.allocatedBytes < complete.allocatedBytes)
    }

    @Test
    fun nativeResolutionStillRestoresAndClampsWithoutAnUnneededUpscale() {
        for (profile in Anime4kProfile.entries) {
            val native = Anime4kSize(1920, 1080)
            val render = plan(profile, native)
            assertEquals(native, render.targets[render.output].size)
            assertTrue(render.passes.any { it.fragment.asset.contains("Restore_CNN") })
            assertTrue(render.passes.last().fragment.prekernel)
            assertFalse(render.passes.any { it.fragment.asset.contains("Upscale_CNN") })
            assertTrue(render.allocatedBytes <= 320L * 1024 * 1024)
        }
    }

    @Test
    fun realtimeBudgetPreservesBoth720pUpscalersAndRestores1080pAtTheSourceResolution() {
        val size = Anime4kSize(1920, 1080)
        val limits = Anime4kSize(8192, 8192)
        for (profile in Anime4kProfile.entries) {
            val stages = fragments(profile)
            val restoration = Anime4kUpscale.lightRestorationPasses(stages, ::upstreamShader)
            val hd = planAnime4kFrame(stages, restoration, Anime4kSize(1280, 720), size, limits, Anime4kRenderTier.Full)
            assertEquals(Anime4kRenderTier.Compact, hd.tier)
            assertTrue(hd.graph.passes.isNotEmpty())
            assertTrue(hd.graph.passes.all { it.fragment.asset == profile.shaderAssets.last() })
            val restored = planAnime4kFrame(stages, restoration, size, size, limits, Anime4kRenderTier.Full)
            assertEquals(Anime4kRenderTier.Restoration, restored.tier)
            assertEquals(size, restored.graph.targets[restored.graph.output].size)
            assertEquals(restoration, restored.graph.passes.map { it.fragment })
            assertEquals(8_294_400L, restored.graph.pixelPasses)
            val native = planAnime4kFrame(stages, restoration, size, size, limits, Anime4kRenderTier.Native)
            assertEquals(Anime4kRenderTier.Native, native.tier)
            assertEquals(size, native.graph.targets[native.graph.output].size)
            assertTrue(native.graph.passes.isEmpty())
        }
    }

    @Test
    fun intermittentOverrunsDowngradeWithoutReactingToPlanSetupOrPulsingBack() {
        val budget = Anime4kFrameBudget()
        val tier = Anime4kRenderTier.Full
        budget.onFrameTimestamp(100_000_000)
        budget.onFrameTimestamp(116_666_667)
        budget.onFrameTimestamp(124_666_667)
        budget.onFrameTimestamp(141_333_334)
        assertEquals(16_666_667L, budget.frameIntervalNs)
        assertFalse(budget.onFrameRendered(tier, 450_000_000, configured = true))
        assertFalse(budget.onFrameRendered(tier, 17_000_000, configured = false))
        assertFalse(budget.onFrameRendered(tier, 5_000_000, configured = false))
        assertFalse(budget.onFrameRendered(tier, 17_000_000, configured = false))
        assertFalse(budget.onFrameRendered(tier, 5_000_000, configured = false))
        assertTrue(budget.onFrameRendered(tier, 17_000_000, configured = false))
        assertEquals(Anime4kRenderTier.Primary, budget.tierLimit)
        repeat(30) { assertFalse(budget.onFrameRendered(budget.tierLimit, 5_000_000, configured = false)) }
        assertEquals(Anime4kRenderTier.Primary, budget.tierLimit)
        repeat(2) { assertFalse(budget.onFrameRendered(Anime4kRenderTier.Compact, 17_000_000, configured = false)) }
        assertTrue(budget.onFrameRendered(Anime4kRenderTier.Compact, 17_000_000, configured = false))
        assertEquals(Anime4kRenderTier.Restoration, budget.tierLimit)
        repeat(2) { assertFalse(budget.onFrameRendered(Anime4kRenderTier.Restoration, 17_000_000, configured = false)) }
        assertTrue(budget.onFrameRendered(Anime4kRenderTier.Restoration, 17_000_000, configured = false))
        assertEquals(Anime4kRenderTier.Native, budget.tierLimit)
    }

    @Test
    fun handlesBacklogWithoutTreatingSeparatedSpikesOrSeeksAsPersistentPressure() {
        val budget = Anime4kFrameBudget()
        val tier = Anime4kRenderTier.Restoration
        fun render(backlogged: Boolean = false) =
            budget.onFrameRendered(tier, 5_000_000, configured = false, inputBacklogged = backlogged)

        assertFalse(render(backlogged = true))
        repeat(8) { assertFalse(render()) }
        repeat(2) { assertFalse(render(backlogged = true)) }
        budget.resetTiming()
        repeat(2) { assertFalse(render(backlogged = true)) }
        assertTrue(render(backlogged = true))
        assertEquals(Anime4kRenderTier.Native, budget.tierLimit)
    }

    @Test
    fun textureLivenessAvoidsFeedbackEvenWhenMainAndStatsAreOverwritten() {
        for (profile in Anime4kProfile.entries) {
            val render = plan(profile, Anime4kSize(320, 180))
            assertTrue(render.passes.none { it.output in it.inputs })
            assertTrue(render.passes.size > render.targets.size)
            assertTrue(render.passes.last().inputs.size == 2)
        }
    }

    @Test
    fun refusesUnexpectedHooksAndUnrenderableDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            Anime4kUpscale.fragmentPasses(Anime4kProfile.Lightweight) { asset ->
                upstreamShader(asset).replaceFirst("//!HOOK MAIN", "//!HOOK LUMA")
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Anime4kRenderGraph(fragments(Anime4kProfile.Lightweight), Anime4kSize(1280, 720),
                Anime4kSize(1920, 1080), Anime4kSize(1500, 1500))
        }
    }
}
