package com.example.kazumispatial.p66caffa2.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.example.kazumispatial.p66caffa2.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
