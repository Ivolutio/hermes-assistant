package dk.foss.jarvis.hermes

import dk.foss.jarvis.data.ConversationRepository

/** Only explicit missing-session rejection, before any response/tool activity, is safe to replay. */
class AssistantSessionRecovery {
    private var attempted = false
    private var activity = false

    fun responseStarted() { activity = true }

    fun tryRecover(error: Throwable): Boolean {
        if (attempted || activity || (error as? HermesHttpError)?.isSessionMissing != true) return false
        attempted = true
        return true
    }
}

/** Assistant entry has no history picker: changing connection starts a clean, correctly scoped conversation. */
suspend fun prepareAssistantConversation(repo: ConversationRepository, currentOrigin: String) {
    if ((repo.origin != null && repo.origin != currentOrigin) ||
        (repo.messages.isNotEmpty() && repo.transport != ChatTransportKind.SESSIONS) ||
        (repo.sessionId != null && repo.origin == null)) {
        repo.restartAssistantSession(repo.activeConversationId, repo.sessionId, repo.origin, currentOrigin)
    }
}
