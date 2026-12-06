package com.example.kazumispatial.p66caffa2.content

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaThemeTest {
    @Test
    fun migratesLegacyBackdropAndRetainsExplicitChoice() {
        assertEquals(CinemaTheme.HomeTheater, CinemaTheme.restore(null))
        assertEquals(CinemaTheme.Black, CinemaTheme.restore(null, legacyBackdrop = false))
        assertEquals(CinemaTheme.HomeTheater, CinemaTheme.restore(null, legacyBackdrop = true))
        assertEquals(CinemaTheme.Black, CinemaTheme.restore("black", legacyBackdrop = true))
        assertEquals(CinemaTheme.HomeTheater, CinemaTheme.restore("unknown", legacyBackdrop = true))
        for (theme in CinemaTheme.entries) {
            assertEquals(theme, CinemaTheme.restore(theme.storedId, legacyBackdrop = false))
        }
    }

    @Test
    fun modelMountsFrameTheVideoBehindItsFarthestPosition() {
        val models = CinemaTheme.entries.mapNotNull { it.roomAsset }
        assertEquals(listOf("home_theater.glb", "grand_cinema.glb"), models.map { it.fileName })
        for (model in models) {
            assertEquals(0f, model.mountHeight * model.widthScale + model.offsetY, 0.0001f)
            val mount = model.mountZ * model.depthScale + model.offsetZ
            assertTrue(mount < -CINEMA_MAX_DISTANCE_METERS)
            assertTrue(model.placedWidth > CINEMA_MAX_WIDTH_METERS)
            val projectedWidth = model.placedWidth * CINEMA_SCREEN_DISTANCE_METERS / model.mountDepth
            assertTrue(projectedWidth in 1.50f..1.60f)
        }
    }

    @Test
    fun photographicThemesSelectSeparatePanoramaAssets() {
        val themes = listOf(CinemaTheme.ClassicalMusicHall, CinemaTheme.MarbleHall)
        assertEquals(
            listOf("music_hall_01.glb", "voortrekker_interior.glb"),
            themes.map { it.panoramaAsset?.fileName },
        )
        for (theme in themes) {
            assertNull(theme.roomAsset)
            assertNull(theme.layout())
        }
    }

    @Test
    fun mountedAuditoriumFitsVideoInsideItsPhysicalOpening() {
        val projection = checkNotNull(CinemaTheme.ArchitecturalAuditorium.projectionSurface)
        val widescreen = projection.fit(DEFAULT_VIDEO_ASPECT)
        assertEquals(7.20f, widescreen.width, 0.0001f)
        assertEquals(4.05f, widescreen.height, 0.0001f)
        assertEquals(10.17f, projection.videoDistance, 0.0001f)
        assertTrue(projection.videoDistance < projection.backingDistance)
        val ultrawide = projection.fit(2.39f)
        assertEquals(widescreen.width, ultrawide.width, 0.0001f)
        assertTrue(ultrawide.height < widescreen.height)
        val portrait = projection.fit(9f / 16f)
        assertEquals(widescreen.height, portrait.height, 0.0001f)
        assertTrue(portrait.width < widescreen.width)
        assertNull(CinemaTheme.GrandCinema.projectionSurface)
    }

    @Test
    fun sceneryUsesDistinctBoundedGeometryEntirelyBehindTheScreen() {
        assertNull(CinemaTheme.Black.layout())
        val layouts = CinemaTheme.entries.mapNotNull { it.layout() }
        val silhouettes = layouts.map { layout -> layout.boxes.map { it.copy(color = CinemaAmbientTint.Neutral) } }
        assertEquals(layouts.size, silhouettes.distinct().size)
        for (layout in layouts) {
            assertTrue(layout.boxes.size in 1..10)
            for (box in layout.boxes) {
                assertTrue(box.width > 0f && box.height > 0f && box.depth > 0f)
                assertTrue(box.z + box.depth / 2f < -2.9f)
                assertTrue(abs(box.x) + box.width / 2f <= 3.65f)
                assertTrue(abs(box.y) + box.height / 2f <= 1.8f)
                assertTrue(-box.z + box.depth / 2f <= 5.0f)
                assertTrue(listOf(box.color.red, box.color.green, box.color.blue).all { it in 0f..1f })
            }
        }
        assertTrue(THEME_WASH_DEPTH < -2.9f)
    }

    @Test
    fun ambientTintPreservesEachDefaultPaletteAndCapsBrightFrames() {
        val neutral = CinemaAmbientTint.Neutral
        val gallery = CinemaTheme.Midnight.layout()!!.wash
        val theater = CinemaTheme.Amber.layout()!!.wash
        assertTrue(gallery.blue - gallery.red > 0.15f)
        assertTrue(theater.red - theater.blue > 0.15f)
        assertEquals(gallery, cinemaThemeWash(gallery, neutral))
        assertEquals(theater, cinemaThemeWash(theater, neutral))
        val redFrame = CinemaAmbientTint(1f, neutral.green, neutral.blue)
        val tinted = cinemaThemeWash(theater, redFrame)
        assertEquals(theater.red + 0.08f, tinted.red, 0.0001f)
        assertEquals(theater.green, tinted.green, 0f)
        assertEquals(theater.blue, tinted.blue, 0f)
    }
}
