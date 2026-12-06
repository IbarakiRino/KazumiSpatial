package com.example.kazumispatial.p66caffa2.video

import kotlin.math.roundToInt

internal enum class Anime4kTargetKind(val bytesPerPixel: Int) {
    Input(4), Color(8), Feature(8),
}

internal data class Anime4kTargetSpec(val size: Anime4kSize, val kind: Anime4kTargetKind) {
    val bytes: Long get() = size.width.toLong() * size.height * kind.bytesPerPixel
}

internal data class Anime4kRenderPass(
    val fragment: Anime4kFragmentPass,
    val inputs: List<Int>,
    val output: Int,
)

/** A plan for one source and destination pair. A save creates a new texture version. */
internal class Anime4kRenderGraph(
    fragments: List<Anime4kFragmentPass>,
    source: Anime4kSize,
    destination: Anime4kSize,
    limits: Anime4kSize,
    allowSupplemental: Boolean = true,
) {
    val passes: List<Anime4kRenderPass>
    val targets: List<Anime4kTargetSpec>
    val output: Int
    val allocatedBytes: Long get() = targets.sumOf { it.bytes }
    val pixelPasses: Long get() = passes.sumOf { pass ->
        val size = targets[pass.output].size
        size.width.toLong() * size.height
    }

    init {
        val main = Anime4kUpscale.MAIN_TEXTURE
        val sourceTarget = Anime4kTargetSpec(source, Anime4kTargetKind.Input)
        val values = mutableListOf(sourceTarget)
        val bindings = mutableMapOf(main to 0, "NATIVE" to 0)
        val draws = mutableListOf<Anime4kRenderPass>()
        val secondary = fragments.lastOrNull { !it.prekernel }?.asset
        fun resolve(name: String): Int = bindings.getValue(if (name == "HOOKED") main else name)
        fun size(name: String): Anime4kSize = if (name == "OUTPUT") destination else values[resolve(name)].size

        for (fragment in fragments) {
            val autoDownscale = fragment.asset.contains("AutoDownscalePre")
            if (!allowSupplemental && (fragment.asset == secondary || autoDownscale)) continue
            val condition = fragment.condition
            if (condition != null && evaluate(condition, ::size) <= 0.0) continue
            val width = evaluate(fragment.width, ::size).roundToInt().coerceAtLeast(1)
            val height = evaluate(fragment.height, ::size).roundToInt().coerceAtLeast(1)
            if (autoDownscale && (width >= size(main).width || height >= size(main).height)) continue
            require(width <= limits.width && height <= limits.height) { "Anime4K pass exceeds GL texture limits" }
            val kind = if (fragment.outputTexture in setOf(main, "STATSMAX")) Anime4kTargetKind.Color else Anime4kTargetKind.Feature
            draws += Anime4kRenderPass(fragment, fragment.inputTextures.map(::resolve), values.size)
            bindings[fragment.outputTexture] = values.size
            values += Anime4kTargetSpec(Anime4kSize(width, height), kind)
        }
        val outputValue = resolve(main)
        val lastReads = IntArray(values.size) { -1 }
        for ((index, draw) in draws.withIndex()) {
            draw.inputs.forEach { lastReads[it] = index }
        }
        lastReads[outputValue] = draws.size

        val slots = IntArray(values.size) { -1 }
        val targetSpecs = mutableListOf(sourceTarget)
        val available = mutableMapOf<Anime4kTargetSpec, ArrayDeque<Int>>()
        slots[0] = 0
        passes = draws.mapIndexed { index, draw ->
            val spec = values[draw.output]
            val slot = available[spec]?.removeFirstOrNull() ?: targetSpecs.size.also { targetSpecs += spec }
            slots[draw.output] = slot
            // Assign the output before releasing inputs to avoid sampling the bound framebuffer.
            for (value in draw.inputs.distinct()) {
                if (value != 0 && lastReads[value] == index) {
                    available.getOrPut(values[value], ::ArrayDeque).addLast(slots[value])
                }
            }
            if (lastReads[draw.output] == -1) available.getOrPut(spec, ::ArrayDeque).addLast(slot)
            draw.copy(inputs = draw.inputs.map { slots[it] }, output = slot)
        }
        output = slots[outputValue]
        targets = targetSpecs
    }

    private fun evaluate(expression: List<String>, size: (String) -> Anime4kSize): Double {
        val stack = ArrayDeque<Double>()
        for (token in expression) {
            when (token) {
                "*", "/", ">", "<" -> {
                    val right = stack.removeLast()
                    val left = stack.removeLast()
                    stack.addLast(when (token) {
                        "*" -> left * right
                        "/" -> left / right
                        ">" -> if (left > right) 1.0 else 0.0
                        else -> if (left < right) 1.0 else 0.0
                    })
                }
                else -> {
                    val literal = token.toDoubleOrNull()
                    if (literal != null) {
                        stack.addLast(literal)
                    } else {
                        val sizeOf = size(token.substringBefore('.'))
                        stack.addLast(when (token.substringAfter('.')) {
                            "w" -> sizeOf.width.toDouble()
                            "h" -> sizeOf.height.toDouble()
                            else -> error("Invalid Anime4K dimension $token")
                        })
                    }
                }
            }
        }
        return stack.single().also { require(it.isFinite()) }
    }
}
