package com.example.kazumispatial.p66caffa2.content

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.menu.MenuItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class CinemaTheme(val storedId: String, @StringRes val label: Int) {
    HomeTheater("home_theater", R.string.cinema_theme_home_theater),
    GrandCinema("grand_cinema", R.string.cinema_theme_grand_cinema),
    ArchitecturalAuditorium("architectural_auditorium", R.string.cinema_theme_architectural_auditorium),
    ClassicalMusicHall("classical_music_hall", R.string.cinema_theme_classical_music_hall),
    MarbleHall("marble_hall", R.string.cinema_theme_marble_hall),
    Black("black", R.string.cinema_theme_black),
    Matte("matte", R.string.cinema_theme_matte),
    Midnight("midnight", R.string.cinema_theme_midnight),
    Amber("amber", R.string.cinema_theme_amber);

    companion object {
        fun restore(storedId: String?, legacyBackdrop: Boolean? = null): CinemaTheme =
            entries.firstOrNull { it.storedId == storedId }
                ?: if (storedId == null && legacyBackdrop == false) Black else HomeTheater
    }
}

internal data class CinemaRoomAsset(
    val fileName: String,
    val mountHeight: Float,
    val mountZ: Float,
    val mountWidth: Float,
    val mountDepth: Float,
    val widthScale: Float,
    val depthScale: Float,
    val brightness: Float,
) {
    val placedWidth: Float get() = mountWidth * widthScale
    val offsetY: Float get() = -mountHeight * widthScale
    val offsetZ: Float get() = -mountDepth - mountZ * depthScale
}

// The original front-wall anchors from Dreama are fitted around the existing adjustable video.
internal val CinemaTheme.roomAsset: CinemaRoomAsset?
    get() = when (this) {
        CinemaTheme.HomeTheater -> homeTheaterAsset
        CinemaTheme.GrandCinema -> grandCinemaAsset
        else -> null
    }

private val homeTheaterAsset = CinemaRoomAsset("home_theater.glb", 1.55f, -3.132f, 3.60f, 3.40f, 0.72f, 0.82f, 0.78f)
private val grandCinemaAsset = CinemaRoomAsset("grand_cinema.glb", 7.40f, -15.42f, 22f, 3.50f, 0.123f, 0.164f, 0.72f)

internal data class CinemaProjectionSurface(
    val width: Float,
    val height: Float,
    val backingDistance: Float,
) {
    val videoDistance: Float get() = backingDistance - 0.03f

    fun fit(aspect: Float): VideoScreenSize =
        fitVideoScreen(width, height, aspect) ?: VideoScreenSize(width, height)
}

// The opening and its matte backing are authored in architectural_auditorium.glb.
private val auditoriumProjection = CinemaProjectionSurface(width = 7.20f, height = 4.05f, backingDistance = 10.20f)

internal val CinemaTheme.projectionSurface: CinemaProjectionSurface?
    get() = auditoriumProjection.takeIf { this == CinemaTheme.ArchitecturalAuditorium }

internal data class CinemaPanoramaAsset(val fileName: String, val brightness: Float)

internal val CinemaTheme.panoramaAsset: CinemaPanoramaAsset?
    get() = when (this) {
        CinemaTheme.ClassicalMusicHall -> classicalMusicHallAsset
        CinemaTheme.MarbleHall -> marbleHallAsset
        else -> null
    }

private val classicalMusicHallAsset = CinemaPanoramaAsset("music_hall_01.glb", 0.76f)
private val marbleHallAsset = CinemaPanoramaAsset("voortrekker_interior.glb", 0.68f)

internal data class CinemaThemeBox(
    val x: Float,
    val y: Float,
    val z: Float,
    val width: Float,
    val height: Float,
    val depth: Float,
    val color: CinemaAmbientTint,
)

internal data class CinemaThemeLayout(
    val wash: CinemaAmbientTint,
    val boxes: List<CinemaThemeBox> = emptyList(),
)

internal const val THEME_WASH_DEPTH = -3.48f
private const val MAX_WASH_SHIFT = 0.08f

// Locations are relative to the fixed room anchor at eye level. All scenery
// stays behind the farthest screen position and its controls.
internal fun CinemaTheme.layout(): CinemaThemeLayout? = when (this) {
    CinemaTheme.Black, CinemaTheme.HomeTheater, CinemaTheme.GrandCinema, CinemaTheme.ArchitecturalAuditorium,
    CinemaTheme.ClassicalMusicHall, CinemaTheme.MarbleHall -> null
    CinemaTheme.Matte -> {
        val slate = CinemaAmbientTint(0.15f, 0.18f, 0.22f)
        val charcoal = CinemaAmbientTint(0.085f, 0.10f, 0.13f)
        val trim = CinemaAmbientTint(0.33f, 0.40f, 0.47f)
        CinemaThemeLayout(
            wash = CinemaAmbientTint(0.23f, 0.27f, 0.33f),
            boxes = listOf(
                CinemaThemeBox(0f, 0.03f, -3.80f, 7.0f, 3.28f, 0.08f, slate),
                CinemaThemeBox(0f, -1.57f, -3.91f, 7.0f, 0.10f, 1.80f, charcoal),
                CinemaThemeBox(0f, -1.43f, -3.38f, 5.90f, 0.07f, 0.10f, charcoal),
                CinemaThemeBox(0f, -1.37f, -3.35f, 5.90f, 0.018f, 0.09f, trim),
            ) + listOf(-1f, 1f).map { side ->
                CinemaThemeBox(side * 3.03f, -0.04f, -3.53f, 0.24f, 3.04f, 0.11f, charcoal)
            },
        )
    }
    CinemaTheme.Midnight -> {
        val navy = CinemaAmbientTint(0.045f, 0.09f, 0.18f)
        val steel = CinemaAmbientTint(0.075f, 0.19f, 0.33f)
        val strip = CinemaAmbientTint(0.14f, 0.38f, 0.56f)
        CinemaThemeLayout(
            wash = CinemaAmbientTint(0.055f, 0.14f, 0.26f),
            boxes = listOf(
                CinemaThemeBox(0f, 0.04f, -3.80f, 7.20f, 3.42f, 0.08f, navy),
                CinemaThemeBox(0f, -1.58f, -3.96f, 7.20f, 0.12f, 1.80f, navy),
                CinemaThemeBox(0f, 1.51f, -3.54f, 6.82f, 0.16f, 0.26f, steel),
                CinemaThemeBox(0f, 1.42f, -3.47f, 6.45f, 0.024f, 0.14f, strip),
            ) + listOf(-1f, 1f).flatMap { side ->
                listOf(
                    CinemaThemeBox(side * 3.16f, -0.01f, -3.60f, 0.56f, 2.76f, 0.12f, steel),
                    CinemaThemeBox(side * 2.92f, -0.01f, -3.48f, 0.026f, 2.68f, 0.13f, strip),
                    CinemaThemeBox(side * 3.31f, -0.01f, -3.48f, 0.015f, 2.68f, 0.13f, strip),
                )
            },
        )
    }
    CinemaTheme.Amber -> {
        val walnut = CinemaAmbientTint(0.20f, 0.095f, 0.065f)
        val umber = CinemaAmbientTint(0.29f, 0.105f, 0.062f)
        val bronze = CinemaAmbientTint(0.55f, 0.28f, 0.13f)
        CinemaThemeLayout(
            wash = CinemaAmbientTint(0.30f, 0.16f, 0.105f),
            boxes = listOf(
                CinemaThemeBox(0f, 0.04f, -3.81f, 7.20f, 3.44f, 0.10f, walnut),
                CinemaThemeBox(0f, -1.58f, -3.98f, 7.20f, 0.12f, 1.88f, walnut),
                CinemaThemeBox(0f, 1.49f, -3.54f, 6.95f, 0.22f, 0.22f, umber),
                CinemaThemeBox(0f, 1.36f, -3.43f, 6.56f, 0.027f, 0.13f, bronze),
                CinemaThemeBox(0f, -1.42f, -3.52f, 6.56f, 0.19f, 0.68f, umber),
                CinemaThemeBox(0f, -1.36f, -3.20f, 6.49f, 0.022f, 0.09f, bronze),
            ) + listOf(-1f, 1f).flatMap { side ->
                listOf(
                    CinemaThemeBox(side * 3.03f, -0.01f, -3.49f, 0.47f, 2.77f, 0.14f, umber),
                    CinemaThemeBox(side * 3.03f, 0.50f, -3.35f, 0.18f, 0.12f, 0.10f, bronze),
                )
            },
        )
    }
}

internal fun cinemaThemeWash(base: CinemaAmbientTint, frameTint: CinemaAmbientTint): CinemaAmbientTint {
    val neutral = CinemaAmbientTint.Neutral
    fun channel(base: Float, sampled: Float, neutral: Float): Float =
        (base + (sampled - neutral).coerceIn(0f, MAX_WASH_SHIFT)).coerceAtMost(1f)
    return CinemaAmbientTint(
        channel(base.red, frameTint.red, neutral.red),
        channel(base.green, frameTint.green, neutral.green),
        channel(base.blue, frameTint.blue, neutral.blue),
    )
}

/** The room anchor retains the independent scene subtrees for this stage's lifetime. */
internal class CinemaThemeHost(private val roomAnchor: Entity) {
    private data class TintedMaterial(val material: UnlitMaterial, val base: CinemaAmbientTint)
    private data class Scene(val root: Entity, val tintedMaterials: List<TintedMaterial>)

    private val scenes = mutableMapOf<CinemaTheme, Scene>()
    private var selected = CinemaTheme.Black
    private var environmentVisible = true

    suspend fun show(theme: CinemaTheme): Boolean {
        if (selected == theme) return true
        val scene = if (theme == CinemaTheme.Black) {
            null
        } else {
            scenes[theme] ?: createScene(theme)?.also { scenes[theme] = it } ?: return false
        }
        if (selected.panoramaAsset != null) {
            scenes.remove(selected)?.root?.destroy()
        } else {
            scenes[selected]?.root?.enabled = false
        }
        scene?.root?.enabled = environmentVisible
        selected = theme
        return true
    }

    fun showEnvironment(visible: Boolean) {
        environmentVisible = visible
        scenes[selected]?.root?.enabled = visible
    }

    fun tint(frame: Color4) {
        val scene = scenes[selected] ?: return
        val frameTint = CinemaAmbientTint(frame.red, frame.green, frame.blue)
        for ((material, base) in scene.tintedMaterials) {
            if (material.valid) material.setBaseColor(cinemaThemeWash(base, frameTint).asColor4())
        }
    }

    private suspend fun createScene(theme: CinemaTheme): Scene? {
        theme.roomAsset?.let { room -> return loadModel(theme, room.fileName, room.brightness, room) }
        theme.panoramaAsset?.let { panorama -> return loadModel(theme, panorama.fileName, panorama.brightness) }
        if (theme == CinemaTheme.ArchitecturalAuditorium) {
            return loadModel(theme, "architectural_auditorium.glb", brightness = 1f)
        }
        return theme.layout()?.let(::buildScene)
    }

    private suspend fun loadModel(
        theme: CinemaTheme,
        fileName: String,
        brightness: Float,
        room: CinemaRoomAsset? = null,
    ): Scene? {
        var loaded: Entity? = null
        return try {
            val root = Entity.loadSuspend("asset://cinema/$fileName").also { loaded = it }
            currentCoroutineContext().ensureActive()
            val materials = root.roomMaterials()
            check(materials.isNotEmpty())
            val tintedMaterials = materials.map { material ->
                val color = material.getBaseColor()
                val base = CinemaAmbientTint(color.red * brightness, color.green * brightness, color.blue * brightness)
                material.setApplyToneMapping(false)
                material.setCullingMode(MaterialCullingMode.NONE)
                material.setDepthTest(true)
                material.setDepthWrite(true)
                material.setBaseColor(base.asColor4())
                TintedMaterial(material, base)
            }
            if (room != null) {
                val transform = root.components[TransformComponent::class.java] ?: TransformComponent().also {
                    root.components.set(it)
                }
                transform.setPosition(Vector3(0f, room.offsetY, room.offsetZ))
                transform.setScaleVector(Vector3(room.widthScale, room.widthScale, room.depthScale))
            }
            currentCoroutineContext().ensureActive()
            check(roomAnchor.addChild(root))
            Log.i(PLAYBACK_TAG, "Cinema model loaded: ${theme.storedId}")
            Scene(root, tintedMaterials)
        } catch (cancelled: CancellationException) {
            loaded?.destroy()
            throw cancelled
        } catch (failure: Exception) {
            loaded?.destroy()
            Log.w(PLAYBACK_TAG, "Cinema model unavailable: ${theme.storedId} (${failure.javaClass.simpleName})", failure)
            null
        }
    }

    private fun buildScene(layout: CinemaThemeLayout): Scene? {
        val root = Entity()
        try {
            val wash = root.addThemeModel(
                MeshResource.createPlane(width = 5.66f, height = 2.78f, cornerRadius = 0.12f),
                Vector3(0f, 0f, THEME_WASH_DEPTH),
                layout.wash,
            )
            for (box in layout.boxes) {
                root.addThemeModel(
                    MeshResource.createBox(Vector3(box.width, box.height, box.depth)),
                    Vector3(box.x, box.y, box.z),
                    box.color,
                )
            }
            check(roomAnchor.addChild(root))
            return Scene(root, listOf(TintedMaterial(wash, layout.wash)))
        } catch (failure: RuntimeException) {
            root.destroy()
            Log.w(PLAYBACK_TAG, "Cinema theme unavailable (${failure.javaClass.simpleName})")
            return null
        }
    }
}

private fun Entity.roomMaterials(): List<UnlitMaterial> = buildList {
    val materials = this@roomMaterials.components[ModelComponent::class.java]?.materials
    if (materials != null) {
        for (index in 0 until materials.size) {
            when (val material = materials[index]) {
                is UnlitMaterial -> add(material)
                is PhysicallyBasedMaterial -> {
                    val texture = material.getBaseColorTexture()
                    if (texture?.valid == true) {
                        val replacement = UnlitMaterial.create(BlendingMode.OPAQUE)
                        replacement.setBaseColorTexture(texture)
                        replacement.setBaseColor(material.getBaseColor())
                        materials[index] = replacement
                        add(replacement)
                    }
                }
            }
        }
    }
    for (child in getChildren()) addAll(child.roomMaterials())
}

private fun Entity.addThemeModel(mesh: MeshResource, position: Vector3, color: CinemaAmbientTint): UnlitMaterial {
    val child = Entity()
    var material: UnlitMaterial? = null
    try {
        check(mesh.valid)
        val appearance = UnlitMaterial.create(BlendingMode.OPAQUE)
        material = appearance
        check(appearance.valid)
        appearance.setBaseColor(color.asColor4())
        appearance.setApplyToneMapping(false)
        appearance.setCullingMode(MaterialCullingMode.NONE)
        appearance.setDepthTest(true)
        appearance.setDepthWrite(true)
        child.components.set(ModelComponent(mesh, appearance))
        child.components.set(TransformComponent().apply { setPosition(position) })
        check(addChild(child))
        return appearance
    } catch (failure: RuntimeException) {
        child.destroy()
        material?.takeIf { it.valid }?.close()
        if (mesh.valid) mesh.close()
        throw failure
    }
}

@Composable
internal fun CinemaThemeOptions(selected: CinemaTheme, enabled: Boolean, onSelect: (CinemaTheme) -> Unit) {
    if (!enabled) return
    Text(stringResource(R.string.cinema_theme_current, stringResource(selected.label)))
    for (theme in CinemaTheme.entries) {
        MenuItem(
            title = { Text(stringResource(theme.label)) },
            subtitle = if (theme == selected) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
            onClick = { onSelect(theme) },
        )
    }
}
