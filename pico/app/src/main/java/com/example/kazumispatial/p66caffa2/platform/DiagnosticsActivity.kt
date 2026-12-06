package com.example.kazumispatial.p66caffa2.platform

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.content.PlaybackDiagnosticEvent
import com.example.kazumispatial.p66caffa2.content.PlaybackDiagnosticSnapshot
import com.example.kazumispatial.p66caffa2.content.PlaybackDiagnostics
import com.example.kazumispatial.p66caffa2.content.RuleResolutionStage
import com.example.kazumispatial.p66caffa2.content.VideoSpace
import com.example.kazumispatial.p66caffa2.content.sanitizeDiagnosticLabel
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DiagnosticsActivity : ComponentActivity() {
    private lateinit var environment: String
    private lateinit var status: TextView
    private lateinit var exportButton: Button

    private val createDocument = registerForActivityResult(
        object : ActivityResultContracts.CreateDocument("text/plain") {
            override fun createIntent(context: Context, input: String): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        },
    ) { uri ->
        if (uri == null) {
            exportButton.isEnabled = true
        } else {
            exportButton.isEnabled = false
            lifecycleScope.launch {
                status.setText(R.string.diagnostics_saving)
                val report = reportText(PlaybackDiagnostics.snapshots.value)
                val saved = withContext(Dispatchers.IO) { saveReport(uri, report) }
                status.setText(if (saved) R.string.diagnostics_saved else R.string.diagnostics_save_failed)
                exportButton.isEnabled = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        environment = describeEnvironment()
        val inset = (24 * resources.displayMetrics.density).roundToInt()
        val report = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        status = TextView(this).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        exportButton = Button(this).apply {
            setText(R.string.diagnostics_export)
            setOnClickListener { chooseDestination() }
        }
        val clearButton = Button(this).apply {
            setText(R.string.diagnostics_clear)
            setOnClickListener {
                PlaybackDiagnostics.clear()
                status.setText(R.string.diagnostics_cleared)
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, inset, inset, inset)
            addView(TextView(context).apply {
                setText(R.string.diagnostics_title)
                textSize = 24f
            })
            addView(exportButton)
            addView(clearButton)
            addView(status)
            addView(report)
            addView(TextView(context).apply {
                setPadding(0, inset, 0, 0)
                setText(R.string.diagnostics_about_title)
                textSize = 18f
            })
            addView(TextView(context).apply { setText(R.string.diagnostics_about) })
            addView(TextView(context).apply {
                setText(R.string.diagnostics_upstream_license_url)
                setTextIsSelectable(true)
            })
        }
        setContentView(ScrollView(this).apply { addView(column) })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PlaybackDiagnostics.snapshots.collect { snapshot ->
                    report.text = reportText(snapshot)
                    clearButton.isEnabled = snapshot.events.isNotEmpty()
                }
            }
        }
    }

    private fun chooseDestination() {
        exportButton.isEnabled = false
        status.text = ""
        try {
            createDocument.launch("kazumi-spatial-diagnostics.txt")
        } catch (_: ActivityNotFoundException) {
            status.setText(R.string.diagnostics_picker_unavailable)
            exportButton.isEnabled = true
        }
    }

    private fun describeEnvironment(): String {
        val app = packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        return buildString {
            appendLine(
                getString(
                    R.string.diagnostics_build,
                    diagnosticLabel(app.versionName.orEmpty()),
                    app.longVersionCode,
                ),
            )
            append(
                getString(
                    R.string.diagnostics_device,
                    diagnosticLabel(Build.MODEL),
                    diagnosticLabel(Build.VERSION.RELEASE),
                    Build.VERSION.SDK_INT,
                ),
            )
        }
    }

    private fun diagnosticLabel(value: String): String =
        sanitizeDiagnosticLabel(value).ifBlank { getString(R.string.diagnostics_unknown) }

    private fun reportText(snapshot: PlaybackDiagnosticSnapshot): String = buildString {
        appendLine(environment)
        appendLine()
        appendLine(getString(R.string.diagnostics_events))
        if (snapshot.discardedEvents > 0) {
            appendLine(getString(R.string.diagnostics_events_omitted, snapshot.discardedEvents))
        }
        if (snapshot.events.isEmpty()) appendLine(getString(R.string.diagnostics_no_events))
        for (event in snapshot.events) {
            appendLine(when (event) {
                is PlaybackDiagnosticEvent.SurfaceChanged ->
                    getString(R.string.diagnostics_surface, spaceLabel(event.space))
                is PlaybackDiagnosticEvent.FirstFrame ->
                    getString(R.string.diagnostics_first_frame, spaceLabel(event.space), event.elapsedMs)
                is PlaybackDiagnosticEvent.PlaybackError ->
                    getString(R.string.diagnostics_playback_error, event.code)
                is PlaybackDiagnosticEvent.RuleResolutionError -> getString(
                    R.string.diagnostics_rule_error,
                    getString(when (event.stage) {
                        RuleResolutionStage.Search -> R.string.diagnostics_rule_search
                        RuleResolutionStage.EpisodeList -> R.string.diagnostics_rule_episodes
                        RuleResolutionStage.Media -> R.string.diagnostics_rule_media
                    }),
                    getString(if (event.timedOut) R.string.diagnostics_rule_timeout else R.string.diagnostics_rule_unavailable),
                )
            })
        }
    }

    private fun spaceLabel(space: VideoSpace?): String = getString(when (space) {
        VideoSpace.Shared -> R.string.diagnostics_shared
        VideoSpace.Cinema -> R.string.diagnostics_cinema
        null -> R.string.diagnostics_detached
    })

    private fun saveReport(uri: Uri, report: String): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        return try {
            val stream = contentResolver.openOutputStream(uri) ?: return false
            stream.bufferedWriter(Charsets.UTF_8).use { it.write(report) }
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
