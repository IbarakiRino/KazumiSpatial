package com.example.kazumispatial.p66caffa2.bridge

import android.app.Application
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.example.kazumispatial.bridge.SpatialBangumiSubject
import com.example.kazumispatial.p66caffa2.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "KazumiCoreBridge"
private const val PROBE_SUBJECT_ID = 253L

class BridgeProbeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = ViewModelProvider(this)[BridgeProbeModel::class.java]
        val status = TextView(this).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val query = Button(this).apply {
            text = getString(R.string.spatial_bridge_query, PROBE_SUBJECT_ID)
            isEnabled = false
            setOnClickListener { model.lookupSubject() }
        }
        val inset = (24 * resources.displayMetrics.density).roundToInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, inset, inset, inset)
            addView(TextView(context).apply {
                setText(R.string.spatial_bridge_title)
                textSize = 24f
            })
            addView(status)
            addView(query)
        }
        setContentView(ScrollView(this).apply { addView(column) })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { state ->
                    val subject = state.subject
                    status.text = if (subject == null) {
                        getString(state.status)
                    } else {
                        val title = subject.localizedTitle.ifBlank { subject.title }
                        getString(R.string.spatial_bridge_result, subject.id, title)
                    }
                    query.isEnabled = state.canQuery
                }
            }
        }
    }
}

internal data class BridgeProbeState(
    @StringRes val status: Int,
    val canQuery: Boolean = false,
    val subject: SpatialBangumiSubject? = null,
)

internal class BridgeProbeModel(application: Application) : AndroidViewModel(application) {
    private val core = SpatialCoreRuntime(application)
    private val screen = MutableStateFlow(BridgeProbeState(R.string.spatial_bridge_starting))
    val state = screen.asStateFlow()

    init {
        viewModelScope.launch {
            if (runProbe("startup") { core.start() } != null) {
                Log.i(TAG, "coreReady")
                screen.value = BridgeProbeState(R.string.spatial_bridge_ready, canQuery = true)
            } else {
                core.close()
                screen.value = BridgeProbeState(R.string.spatial_bridge_start_failed)
            }
        }
    }

    fun lookupSubject() {
        if (!screen.value.canQuery) return
        screen.value = BridgeProbeState(R.string.spatial_bridge_loading)
        viewModelScope.launch {
            val subject = runProbe("lookup") { core.getSubject(PROBE_SUBJECT_ID) }
            if (subject == null) {
                screen.value = BridgeProbeState(R.string.spatial_bridge_query_failed, canQuery = true)
            } else {
                Log.i(TAG, "subjectReceived id=${subject.id}")
                screen.value =
                    BridgeProbeState(R.string.spatial_bridge_ready, canQuery = true, subject = subject)
            }
        }
    }

    override fun onCleared() {
        core.close()
    }

    private suspend fun <T> runProbe(operation: String, action: suspend () -> T): T? =
        try {
            action()
        } catch (timeout: TimeoutCancellationException) {
            Log.w(TAG, "$operation timed out")
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RuntimeException) {
            Log.e(TAG, "$operation failed (${failure.javaClass.simpleName})")
            null
        } catch (failure: LinkageError) {
            Log.e(TAG, "$operation could not load Flutter (${failure.javaClass.simpleName})")
            null
        }
}
