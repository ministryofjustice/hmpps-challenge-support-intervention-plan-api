package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.service

import com.microsoft.applicationinsights.TelemetryClient
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.CaseNote
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.toJdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.jda.JdaClient
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.config.CsipAssistConfig
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaAsyncFallbackException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.CaseNoteAnalysisItem
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.request.CaseNotesLookupRequest
import java.util.UUID

@Service
class JdaService(
  private val caseNotesService: CaseNotesService,
  private val jdaClient: JdaClient,
  private val csipAssistConfig: CsipAssistConfig,
  private val telemetryClient: TelemetryClient,
  @Value("\${jda.prompt-key}")
  private val promptKey: String,
  @Value("\${jda.prompt-version:1}")
  private val promptVersion: Int,
  @Value("\${feature.csip-assist}")
  private val featureFlag: Boolean,
  @Value("\${jda.validity-identifier.enabled:false}")
  private val validityIdentifierEnabled: Boolean,
) {

  private companion object {
    private const val CASE_NOTES_QUEUED_METRIC = "CaseNotesQueued"
    private const val INVESTIGATIONS_PROCESSED_METRIC = "InvestigationsProcessed"
    private const val SUBMISSION_TYPE_DIMENSION = "submissionType"
    private const val PRISON_CODE_DIMENSION = "prisonCode"
    private const val INVESTIGATION_ID_DIMENSION = "investigationId"
    private val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  fun submitCaseNotesForAnalysis(
    offenderIdentifier: String,
    prisonCode: String,
    correlationId: String,
  ) {
    if (!isFeatureEnabledOrPrisonActive(prisonCode)) {
      log.debug("Skipping JDA enqueue for correlationId={}, prisonCode={} (feature disabled or prison not active)", correlationId, prisonCode)
      return
    }

    val caseNotes =
      caseNotesService.getCaseNotes(
        CaseNotesLookupRequest(
          offenderIdentifier = offenderIdentifier,
        ),
      )

    val caseNoteCount = caseNotes.content.size
    if (caseNoteCount > 0) {
      log.info("Queueing case notes for JDA analysis for correlationId={}, offenderIdentifier={}, prisonCode={}", correlationId, offenderIdentifier, prisonCode)
      try {
        jdaClient.queueRequest(
          caseNotes.toJdaRequest(correlationId, promptKey, promptVersion, validityIdentifierEnabled),
        )
        trackCaseNotesQueuedMetric(prisonCode, caseNoteCount, "initial")
        trackInvestigationProcessedMetric(prisonCode, correlationId, "initial")
      } catch (e: Exception) {
        log.error("Failed to submit case notes for JDA analysis for investigationId={}", correlationId, e)
        throw e
      }
      log.info("Queued {} case notes for JDA analysis for correlationId={}", caseNoteCount, correlationId)
    } else {
      log.info("No case notes found for offenderIdentifier={} to queue for JDA analysis for correlationId={}", offenderIdentifier, correlationId)
    }
  }

  fun submitCaseNotesForReAnalysis(
    offenderIdentifier: String,
    investigationId: UUID,
    caseNoteId: UUID,
  ): JdaRequestResponse? {
    val caseNote = caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)
    if (caseNote == null) {
      log.warn(
        "Unable to retrieve case note {} for offenderIdentifier={} during JDA re-analysis for investigationId={}",
        caseNoteId,
        offenderIdentifier,
        investigationId,
      )
      return null
    }

    val prisonCode = caseNote.locationId
    if (!isFeatureEnabledOrPrisonActive(prisonCode)) {
      log.debug(
        "Skipping JDA re-analysis for investigationId={}, prisonCode={} (feature disabled or prison not active)",
        investigationId,
        prisonCode,
      )
      return null
    }

    val request = buildJdaRequest(
      correlationId = investigationId.toString(),
      caseNote = caseNote,
    )

    log.info(
      "Submitting case note {} for JDA re-analysis with investigationId={}, offenderIdentifier={}, prisonCode={}",
      caseNoteId,
      investigationId,
      offenderIdentifier,
      prisonCode,
    )
    return try {
      val response = jdaClient.submitRequest(request)
      trackCaseNotesQueuedMetric(prisonCode, 1, "reanalysis")
      trackInvestigationProcessedMetric(prisonCode, investigationId.toString(), "reanalysis")
      response
    } catch (e: JdaAsyncFallbackException) {
      fallBackToAsynchronousSubmission(
        request = request,
        prisonCode = prisonCode,
        investigationId = investigationId,
        correlationId = request.correlationId,
        prisonerNumber = offenderIdentifier,
        cause = e,
      )
    } catch (e: Exception) {
      log.error(
        "Failed to submit case note for JDA re-analysis for investigationId={}, caseNoteId={}",
        investigationId,
        caseNoteId,
        e,
      )
      throw e
    }
  }

  private fun fallBackToAsynchronousSubmission(
    request: JdaRequest<List<CaseNoteAnalysisItem>>,
    prisonCode: String,
    investigationId: UUID,
    correlationId: String,
    prisonerNumber: String,
    cause: JdaAsyncFallbackException,
  ): JdaRequestResponse? {
    log.warn(
      "JDA synchronous request failed with a retryable gateway error. Falling back to asynchronous submission. " +
        "investigationId={}, correlationId={}, prisonerNumber={}",
      investigationId,
      correlationId,
      prisonerNumber,
      cause,
    )
    return try {
      jdaClient.queueRequest(request)
      log.info(
        "JDA asynchronous fallback submission succeeded. investigationId={}, correlationId={}, prisonerNumber={}",
        investigationId,
        correlationId,
        prisonerNumber,
      )
      trackCaseNotesQueuedMetric(prisonCode, 1, "reanalysis-fallback")
      trackInvestigationProcessedMetric(prisonCode, correlationId, "reanalysis-fallback")
      null
    } catch (fallbackException: Exception) {
      log.error(
        "JDA asynchronous fallback submission failed. investigationId={}, correlationId={}, prisonerNumber={}",
        investigationId,
        correlationId,
        prisonerNumber,
        fallbackException,
      )
      throw fallbackException
    }
  }

  fun getCaseNoteAnnotationsFromQueue() = try {
    jdaClient.getCaseNoteAnnotationsFromQueue()
  } catch (e: Exception) {
    log.error("Failed to retrieve JDA analysis results from queue", e)
    throw e
  }

  fun acknowledgeCaseNoteAnnotationsMessage(receiptId: String) {
    jdaClient.acknowledgeCaseNoteAnnotationsMessage(receiptId)
  }

  private fun isFeatureEnabledOrPrisonActive(prisonCode: String): Boolean = featureFlag && csipAssistConfig.isActivePrison(prisonCode)

  private fun trackCaseNotesQueuedMetric(prisonCode: String, caseNoteCount: Int, submissionType: String) {
    telemetryClient.trackMetric(
      CASE_NOTES_QUEUED_METRIC,
      caseNoteCount.toDouble(),
      null,
      null,
      null,
      null,
      mapOf(
        SUBMISSION_TYPE_DIMENSION to submissionType,
        PRISON_CODE_DIMENSION to prisonCode,
      ),
    )
  }

  private fun trackInvestigationProcessedMetric(prisonCode: String, investigationId: String, submissionType: String) {
    telemetryClient.trackMetric(
      INVESTIGATIONS_PROCESSED_METRIC,
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        SUBMISSION_TYPE_DIMENSION to submissionType,
        PRISON_CODE_DIMENSION to prisonCode,
        INVESTIGATION_ID_DIMENSION to investigationId,
      ),
    )
  }

  private fun buildJdaRequest(
    correlationId: String,
    caseNote: CaseNote,
  ): JdaRequest<List<CaseNoteAnalysisItem>> = listOf(caseNote).toJdaRequest(correlationId, promptKey, promptVersion, validityIdentifierEnabled)
}
