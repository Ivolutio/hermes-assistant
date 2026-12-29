package dk.foss.jarvis.data

import dk.foss.jarvis.hermes.HermesHttpError
import dk.foss.jarvis.net.BlockedRequest

/**
 * Maps low-level connection/test exceptions to user-facing messages.
 *
 * No implementation details (socket errors, HTTP status codes, gate rejection
 * reasons) are exposed to the user — only safe, actionable messages.
 */
object ConnectionErrorMapper {

    /**
     * Map a failure from [HermesClient.testConnection] to a semantic user
     * message.  The returned string is always safe for direct display in the
     * UI — it never contains technical stack traces, IP addresses, or
     * implementation-specific codes.
     *
     * @param throwable the failure from HermesClient.testConnection()
     * @return a user-friendly error message starting with ✕
     */
    fun mapTestConnectionError(to: Throwable): String {
        return when (to) {
            is HermesHttpError -> {
                // rpcCode can be null; message is always present (non-nullable).
                val detail = to.rpcCode ?: to.message
                when {
                    detail.contains("auth", ignoreCase = true) ||
                            detail.contains("unauthorized", ignoreCase = true) ||
                            detail.contains("forbidden", ignoreCase = true) ||
                            detail == "401" ||
                            detail == "403" ||
                            detail.contains("gateway_auth", ignoreCase = true) -> {
                        "Authentication failed. Check your API key."
                    }
                    detail.contains("session_not_found", ignoreCase = true) ||
                            detail == "404" -> {
                        "Unable to connect. Check the server URL."
                    }
                    else -> {
                        "Unable to connect to the server. Check your connection."
                    }
                }
            }
            is BlockedRequest -> {
                "Connection not permitted."
            }
            // HttpDowngradeNotAllowed extends InvalidConnectionSettings, so check it first.
            is HttpDowngradeNotAllowed -> {
                "Cannot switch from HTTPS to HTTP. Keeping the previous configuration."
            }
            is InvalidConnectionSettings -> {
                "Invalid address. Check the URL format."
            }
            else -> {
                // Generic network error — no implementation details exposed
                "Unable to connect to the server. Check your connection."
            }
        }
    }

    /**
     * Map a settings-save / updateConnection failure to a semantic message.
     * Used when the UI wants to display why the settings were not saved.
     *
     * @return a user-friendly error message starting with ✕
     */
    fun mapSaveError(to: Throwable): String {
        return when (to) {
            is HttpDowngradeNotAllowed -> {
                "Cannot switch from HTTPS to HTTP. Keeping the previous configuration."
            }
            is InvalidConnectionSettings -> {
                "Invalid address. Check the URL format."
            }
            is BlockedRequest -> {
                "Connection not permitted."
            }
            else -> {
                "Unable to save configuration. Try again later."
            }
        }
    }
}