package com.example.kazumispatial.p66caffa2.video

private const val LIGHT_RESTORATION = "shaders/Anime4K_Restore_CNN_S.glsl"

internal enum class Anime4kProfile(private val efficiency: Boolean) {
    Lightweight(true),
    HighQuality(false);

    // These are the ordered shader lists used by Kazumi's mpv player.
    val shaderAssets: List<String>
        get() = buildList {
            add("Anime4K_Clamp_Highlights.glsl")
            if (efficiency) {
                add("Anime4K_Restore_CNN_M.glsl")
                add("Anime4K_Restore_CNN_S.glsl")
                add("Anime4K_Upscale_CNN_x2_M.glsl")
            } else {
                add("Anime4K_Restore_CNN_VL.glsl")
                add("Anime4K_Upscale_CNN_x2_VL.glsl")
            }
            add("Anime4K_AutoDownscalePre_x2.glsl")
            add("Anime4K_AutoDownscalePre_x4.glsl")
            val secondary = if (efficiency) "S" else "M"
            add("Anime4K_Upscale_CNN_x2_$secondary.glsl")
        }.map { "shaders/$it" }
}

internal data class Anime4kFragmentPass(
    val asset: String,
    val prekernel: Boolean,
    val inputTextures: List<String>,
    val outputTexture: String,
    val width: List<String>,
    val height: List<String>,
    val condition: List<String>?,
    val glsl: String,
)

/** Translates the bundled mpv hooks to GLES without changing the model's weights or shader bodies. */
internal object Anime4kUpscale {
    const val MAIN_TEXTURE = "MAIN"
    private val passBoundary = Regex("(?m)^//!DESC ")

    // Model image coordinates increase down from the top row. GL textures remain bottom-left.
    val vertexShader = """
        #version 300 es
        precision highp float;
        out vec2 imagePosition;

        void main() {
            vec2 uv = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            imagePosition = vec2(uv.x, 1.0 - uv.y);
            gl_Position = vec4(2.0 * uv - 1.0, 0.0, 1.0);
        }
    """.trimIndent()

    fun samplerUniform(texture: String): String = "input_$texture"

    fun fragmentPasses(profile: Anime4kProfile, readAsset: (String) -> String): List<Anime4kFragmentPass> =
        profile.shaderAssets.flatMap { asset -> parseAsset(asset, readAsset(asset)) }
            // mpv executes the PREKERNEL clamp after every MAIN hook and before the final scaler.
            .sortedBy { it.prekernel }

    fun lightRestorationPasses(
        fragments: List<Anime4kFragmentPass>,
        readAsset: (String) -> String,
    ): List<Anime4kFragmentPass> = fragments.filter { it.asset == LIGHT_RESTORATION }
        .ifEmpty { parseAsset(LIGHT_RESTORATION, readAsset(LIGHT_RESTORATION)) }

    private fun parseAsset(asset: String, source: String): List<Anime4kFragmentPass> {
        val blocks = source.split(passBoundary)
        require(blocks.size > 1) { "Missing Anime4K passes in $asset" }
        val attribution = blocks.first().trimEnd()
        return blocks.drop(1).map { block ->
            val lines = block.lines()
            val directives = lines.drop(1).takeWhile { it.startsWith("//!") }
                .map { it.removePrefix("//!").trim().split(' ', limit = 2) }
                .groupBy({ it.first() }, { it.last().trim() })
            require(directives.keys.all { it in setOf("HOOK", "BIND", "SAVE", "WIDTH", "HEIGHT", "WHEN", "COMPONENTS") })
            val hook = directives.getValue("HOOK").single()
            require(hook == MAIN_TEXTURE || hook == "PREKERNEL")
            val inputs = directives.getValue("BIND")
            require(inputs.distinct() == inputs)
            val output = directives["SAVE"]?.single() ?: MAIN_TEXTURE
            require(directives["COMPONENTS"]?.single() in setOf(null, "1", "4"))
            val hookSource = lines.drop(directives.values.sumOf { it.size } + 1).joinToString("\n").trimEnd()
            require("vec4 hook()" in hookSource) { "Missing Anime4K hook in $asset" }
            val glsl = buildString {
                appendLine("#version 300 es")
                appendLine(attribution)
                appendLine("precision highp float;")
                appendLine("precision highp int;")
                appendLine("precision highp sampler2D;")
                appendLine("in vec2 imagePosition;")
                appendLine("out vec4 fragmentColor;")
                for (texture in inputs) {
                    val sampler = samplerUniform(texture)
                    appendLine("uniform sampler2D $sampler;")
                    appendLine("#define ${texture}_pos imagePosition")
                    appendLine("#define ${texture}_size vec2(textureSize($sampler, 0))")
                    appendLine("#define ${texture}_pt (1.0 / ${texture}_size)")
                    appendLine("vec4 ${texture}_tex(vec2 p) { return texture($sampler, vec2(p.x, 1.0 - p.y)); }")
                    appendLine("#define ${texture}_texOff(d) ${texture}_tex(${texture}_pos + (d) * ${texture}_pt)")
                }
                if (hook == MAIN_TEXTURE && "HOOKED" in inputs && MAIN_TEXTURE !in inputs) {
                    // Clamp_Highlights refers to the bound MAIN hook both as HOOKED and MAIN.
                    appendLine("#define MAIN_texOff HOOKED_texOff")
                }
                appendLine(hookSource)
                appendLine("void main() { fragmentColor = hook(); }")
            }
            fun expression(name: String) = directives[name]?.single()?.split(Regex("\\s+"))
            Anime4kFragmentPass(
                asset, hook == "PREKERNEL", inputs, output,
                expression("WIDTH") ?: listOf("HOOKED.w"),
                expression("HEIGHT") ?: listOf("HOOKED.h"),
                expression("WHEN"), glsl,
            )
        }
    }
}
