package com.example.kazumispatial.p66caffa2.video

internal enum class Anime4kRenderTier {
    Full, Primary, Compact, Restoration, Native;

    fun lighter(): Anime4kRenderTier = entries.getOrElse(ordinal + 1) { Native }
}

internal data class Anime4kPlan(val tier: Anime4kRenderTier, val graph: Anime4kRenderGraph)

internal fun planAnime4kFrame(
    fragments: List<Anime4kFragmentPass>,
    restoration: List<Anime4kFragmentPass>,
    input: Anime4kSize,
    destination: Anime4kSize,
    limits: Anime4kSize,
    tierLimit: Anime4kRenderTier,
): Anime4kPlan {
    // Bound work as well as allocation. A texture pool with few live handles can
    // still incur dozens of reads and writes for every decoded frame.
    val compactAsset = fragments.last { !it.prekernel }.asset
    for (tier in Anime4kRenderTier.entries.drop(tierLimit.ordinal)) {
        val stages = when (tier) {
            Anime4kRenderTier.Full, Anime4kRenderTier.Primary -> fragments
            Anime4kRenderTier.Compact -> fragments.filter { it.asset == compactAsset }
            Anime4kRenderTier.Restoration -> {
                if (destination.width < input.width || destination.height < input.height) continue
                restoration
            }
            Anime4kRenderTier.Native -> emptyList()
        }
        val graph = Anime4kRenderGraph(stages, input, destination, limits, tier != Anime4kRenderTier.Primary)
        if (tier == Anime4kRenderTier.Native) return Anime4kPlan(tier, graph)
        val pixelBudget = if (tier == Anime4kRenderTier.Full) 8_000_000L else 12_000_000L
        if (graph.passes.isNotEmpty() && graph.pixelPasses <= pixelBudget && graph.allocatedBytes <= MAX_TARGET_BYTES) {
            return Anime4kPlan(tier, graph)
        }
    }
    error("Missing native Anime4K fallback")
}

private const val MAX_TARGET_BYTES = 320L * 1024 * 1024
private const val INTERVAL_WINDOW = 7
private const val RENDER_WINDOW = 8
private const val OVER_BUDGET_LIMIT = 3

/** A clip only moves to a cheaper tier, so its image does not pulse between modes. */
internal class Anime4kFrameBudget {
    var tierLimit = Anime4kRenderTier.Full
        private set
    var frameIntervalNs = 1_000_000_000L / 24
        private set

    private var previousFrameNs = 0L
    private val recentIntervals = ArrayDeque<Long>(INTERVAL_WINDOW)
    private val recentOverruns = ArrayDeque<Boolean>(RENDER_WINDOW)

    fun onFrameTimestamp(timestampNs: Long) {
        val delta = timestampNs - previousFrameNs
        if (previousFrameNs > 0 && delta in 8_000_000L..70_000_000L) {
            if (recentIntervals.size == INTERVAL_WINDOW) recentIntervals.removeFirst()
            recentIntervals.addLast(delta)
            // Catch-up and skipped frames can produce outliers in either direction.
            if (recentIntervals.size >= 3) frameIntervalNs = recentIntervals.sorted()[recentIntervals.size / 2]
        }
        previousFrameNs = timestampNs
    }

    fun onFrameRendered(
        tier: Anime4kRenderTier,
        elapsedNs: Long,
        configured: Boolean,
        inputBacklogged: Boolean = false,
    ): Boolean {
        if (configured || tier == Anime4kRenderTier.Native) {
            recentOverruns.clear()
            return false
        }
        if (recentOverruns.size == RENDER_WINDOW) recentOverruns.removeFirst()
        recentOverruns.addLast(inputBacklogged || elapsedNs > frameIntervalNs * 9 / 10)
        if (recentOverruns.count { it } < OVER_BUDGET_LIMIT) return false
        tierLimit = tier.lighter()
        recentOverruns.clear()
        return true
    }

    fun resetTiming() {
        previousFrameNs = 0L
        recentIntervals.clear()
        recentOverruns.clear()
    }
}
