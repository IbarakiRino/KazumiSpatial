package com.example.kazumispatial.p66caffa2.content

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class VideoOutputRoutesTest {
    @Test
    fun keepsSharedVideoUntilCinemaHasAVisibleSurface() {
        val shared = ready(VideoSpace.Shared)
        val cinema = VideoOutputRoute<Any>(VideoSpace.Cinema)
        val routes = VideoOutputRoutes<Any>().apply {
            add(shared)
            add(cinema)
        }

        cinema.visible = true
        assertSame(shared, routes.preferred())
        cinema.surface = Any()
        assertSame(cinema, routes.preferred())
    }

    @Test
    fun returnsToSharedWhenCinemaBecomesHiddenOrDetaches() {
        val shared = ready(VideoSpace.Shared)
        val cinema = ready(VideoSpace.Cinema)
        val routes = VideoOutputRoutes<Any>().apply {
            add(cinema)
            add(shared)
        }

        assertSame(cinema, routes.preferred())
        cinema.visible = false
        assertSame(shared, routes.preferred())
        cinema.visible = true
        routes.remove(cinema)
        assertSame(shared, routes.preferred())
    }

    @Test
    fun lateDetachmentDoesNotRemoveTheReplacementWindow() {
        val old = ready(VideoSpace.Shared)
        val replacement = ready(VideoSpace.Shared)
        val routes = VideoOutputRoutes<Any>().apply {
            add(old)
            add(replacement)
            remove(old)
        }

        assertSame(replacement, routes.preferred())
    }

    @Test
    fun hasNoOutputWhenEveryWindowIsHidden() {
        val shared = ready(VideoSpace.Shared).apply { visible = false }
        val cinema = ready(VideoSpace.Cinema).apply { visible = false }
        val routes = VideoOutputRoutes<Any>().apply {
            add(shared)
            add(cinema)
        }

        assertNull(routes.preferred())
    }

    private fun ready(space: VideoSpace) = VideoOutputRoute<Any>(space).apply {
        surface = Any()
        visible = true
    }
}
