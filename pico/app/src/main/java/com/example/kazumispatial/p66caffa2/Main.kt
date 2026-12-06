package com.example.kazumispatial.p66caffa2

import com.example.kazumispatial.p66caffa2.content.CINEMA_STAGE_ID
import com.example.kazumispatial.p66caffa2.content.CinemaPage
import com.example.kazumispatial.p66caffa2.content.KazumiHome
import com.example.kazumispatial.p66caffa2.content.KazumiHomeState
import com.example.kazumispatial.p66caffa2.content.PlaybackSession
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        val session = PlaybackSession()
        val home = KazumiHomeState()
        DefaultWindowContainer {
            PicoTheme {
                KazumiHome(session, home)
            }
        }
        Stage(id = CINEMA_STAGE_ID) {
            PicoTheme {
                CinemaPage(session, home.playback, onChangeSource = { home.requestSourceSwitch(session) })
            }
        }
    }
