package com.example.kazumispatial.p66caffa2.content

import com.example.kazumispatial.bridge.FlutterError
import com.example.kazumispatial.bridge.SpatialCoreApi
import com.example.kazumispatial.bridge.SpatialWebDavResult
import com.example.kazumispatial.bridge.SpatialWebDavSettings
import com.example.kazumispatial.p66caffa2.bridge.SpatialCoreRuntime
import kotlinx.coroutines.CancellationException

internal class FlutterWebDavSync(private val runtime: SpatialCoreRuntime) : WebDavSync {
    override suspend fun settings(): WebDavSettings =
        request { getWebDavSettings() }.toWebDavSettings()

    override suspend fun save(settings: WebDavSettings): WebDavSettings =
        request { saveWebDavSettings(settings.toSpatialSettings()) }.toWebDavSettings()

    override suspend fun test(settings: WebDavSettings) {
        request { testWebDavConnection(settings.toSpatialSettings()) }.requireSuccess()
    }

    override suspend fun syncHistory() {
        request { syncWebDavHistory() }.requireSuccess()
    }

    private suspend fun <T> request(operation: suspend SpatialCoreApi.() -> T): T =
        try {
            // Dart owns the WebDAV deadline and completes any local merge before replying.
            runtime.request(timeoutMs = null, query = operation)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: FlutterError) {
            throw WebDavFailure(failure.code.toFailureReason())
        } catch (_: Exception) {
            throw WebDavFailure(WebDavFailureReason.Unavailable)
        }
}

private fun SpatialWebDavSettings.toWebDavSettings() = WebDavSettings(
    endpoint = url,
    username = username,
    hasSavedPassword = hasSavedPassword,
)

private fun WebDavSettings.toSpatialSettings() = SpatialWebDavSettings(
    url = endpoint,
    username = username,
    password = password,
    hasSavedPassword = false,
)

private fun SpatialWebDavResult.requireSuccess() {
    if (!success) throw WebDavFailure(code.toFailureReason())
}

private fun String.toFailureReason() = when (this) {
    "webdav_invalid_settings" -> WebDavFailureReason.InvalidSettings
    "webdav_not_configured" -> WebDavFailureReason.NotConfigured
    "webdav_authentication_failed" -> WebDavFailureReason.AuthenticationFailed
    "webdav_timeout" -> WebDavFailureReason.Timeout
    "webdav_connection_failed" -> WebDavFailureReason.ConnectionFailed
    "webdav_sync_failed" -> WebDavFailureReason.SyncFailed
    "webdav_history_format_unsupported" -> WebDavFailureReason.HistoryFormatUnsupported
    "webdav_history_conflict" -> WebDavFailureReason.HistoryConflict
    "webdav_history_version_unavailable" -> WebDavFailureReason.HistoryVersionUnavailable
    else -> WebDavFailureReason.Unavailable
}
