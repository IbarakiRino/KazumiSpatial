package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DanmakuPreferenceStoreTest {
    @Test
    fun valuesReloadAndScopedResetRetainsOtherKeys() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filename = "danmaku-test-${UUID.randomUUID()}"
        val preferences = context.getSharedPreferences(filename, Context.MODE_PRIVATE)
        try {
            preferences.edit().putInt("unrelated", 17).apply()
            val selected = DanmakuPreferences(60, 125, DanmakuDensity.High, 75)
            DanmakuPreferenceStore(preferences).update { selected }

            val reloaded = DanmakuPreferenceStore(preferences)
            assertEquals(selected, reloaded.value)
            reloaded.reset()

            assertEquals(DanmakuPreferences(), DanmakuPreferenceStore(preferences).value)
            assertEquals(17, preferences.getInt("unrelated", 0))
        } finally {
            context.deleteSharedPreferences(filename)
        }
    }
}
