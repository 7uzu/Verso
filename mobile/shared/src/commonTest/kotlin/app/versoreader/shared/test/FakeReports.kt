package app.versoreader.shared.test

import app.versoreader.shared.core.ExitReport
import app.versoreader.shared.core.FeedbackPreview
import app.versoreader.shared.core.FeedbackPreviewResult
import app.versoreader.shared.core.PendingPrompt
import app.versoreader.shared.core.ReportFile
import app.versoreader.shared.core.ReportResult
import app.versoreader.shared.core.Reports
import kotlinx.coroutines.flow.MutableStateFlow

/** Records every call and answers with success, unless [result] or [previewResult] says otherwise. */
class FakeReports : Reports {
    data class SentFeedback(val message: String, val contact: String?, val includeLogs: Boolean, val previewId: Long?)

    override val pendingPrompt = MutableStateFlow<PendingPrompt?>(null)

    /** The outcome of everything but a preview; null refuses. */
    var result: ReportResult? = ReportResult.Done

    /** The files of the next preview. */
    var previewFiles = listOf(ReportFile("verso.log", "a log line"))

    /** When set, [previewFeedback] answers this instead of [previewFiles]. */
    var previewResult: FeedbackPreviewResult? = null

    val ingested = mutableListOf<ExitReport>()
    val sent = mutableListOf<String>()
    val dismissed = mutableListOf<String>()
    val feedback = mutableListOf<SentFeedback>()
    var flushes = 0
    var previews = 0L

    override suspend fun ingestExit(report: ExitReport): ReportResult? {
        ingested += report
        return result
    }

    override fun flushIfEnabled() {
        flushes++
    }

    override suspend fun sendPending(promptId: String): ReportResult? {
        sent += promptId
        return resolve(promptId)
    }

    override suspend fun dismissPending(promptId: String): ReportResult? {
        dismissed += promptId
        return resolve(promptId)
    }

    /** Refuses an id that isn't the prompt's, as Rust does. */
    private fun resolve(promptId: String): ReportResult? {
        if (result != ReportResult.Done) return result
        if (pendingPrompt.value?.id != promptId) return ReportResult.Failed
        pendingPrompt.value = null
        return result
    }

    override suspend fun previewFeedback(): FeedbackPreviewResult {
        previews++
        return previewResult ?: FeedbackPreviewResult.Ready(FeedbackPreview(previews, previewFiles))
    }

    override suspend fun sendFeedback(
        message: String,
        contact: String?,
        includeLogs: Boolean,
        previewId: Long?,
    ): ReportResult? {
        feedback += SentFeedback(message, contact, includeLogs, previewId)
        return result
    }
}
