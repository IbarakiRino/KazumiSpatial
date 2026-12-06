package com.example.kazumispatial.p66caffa2.content

internal interface WebDavSync {
    suspend fun settings(): WebDavSettings
    suspend fun save(settings: WebDavSettings): WebDavSettings
    suspend fun test(settings: WebDavSettings)
    suspend fun syncHistory()
}

internal data class WebDavSettings(
    val endpoint: String = "",
    val username: String = "",
    val password: String? = null,
    val hasSavedPassword: Boolean = false,
) {
    override fun toString(): String = "WebDavSettings(hasSavedPassword=$hasSavedPassword)"
}

internal enum class WebDavFailureReason {
    InvalidSettings,
    NotConfigured,
    AuthenticationFailed,
    Timeout,
    ConnectionFailed,
    SyncFailed,
    HistoryFormatUnsupported,
    HistoryConflict,
    HistoryVersionUnavailable,
    Unavailable,
}

internal class WebDavFailure(val reason: WebDavFailureReason) : Exception()
