package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.service

import com.microsoft.applicationinsights.TelemetryClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito.never
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.CaseNote
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.CaseNoteAmendment
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.CaseNotesMetadata
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes.CaseNotesResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.jda.JdaClient
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.config.CsipAssistConfig
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.BehaviourType
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.JdaDequeueResponseStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaAsyncFallbackException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.CaseNoteAnalysisItem
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponseData
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponseMetadata
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaMetadata
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaPrompt
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestType
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JustifyingSpan
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.request.CaseNotesLookupRequest
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

@ExtendWith(OutputCaptureExtension::class)
class JdaServiceTest {

  private val caseNotesService = mock<CaseNotesService>()
  private val jdaClient = mock<JdaClient>()
  private val csipAssistConfig = mock<CsipAssistConfig>()
  private val telemetryClient = mock<TelemetryClient>()

  private val service =
    JdaService(
      caseNotesService,
      jdaClient,
      csipAssistConfig,
      telemetryClient,
      "case-note-analysis",
      1,
      true,
      true,
    )

  private val serviceWithFeatureDisabled =
    JdaService(
      caseNotesService,
      jdaClient,
      csipAssistConfig,
      telemetryClient,
      "case-note-analysis",
      1,
      false,
      true,
    )

  private val serviceWithValidityIdentifierDisabled =
    JdaService(
      caseNotesService,
      jdaClient,
      csipAssistConfig,
      telemetryClient,
      "case-note-analysis",
      1,
      true,
      false,
    )

  private val offenderIdentifier = "A1234AA"
  private val prisonCode = "NMI"
  private val correlationId = UUID.randomUUID().toString()
  private val investigationId = UUID.randomUUID()
  private val caseNoteId = UUID.fromString("f4ee95d0-49a4-46a2-a485-b8f26f089170")

  @Test
  fun `submitCaseNotesForAnalysis queues request when feature enabled and prison active`() {
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(caseNotesService.getCaseNotes(any(), any())).thenReturn(testCaseNotesResponse())

    service.submitCaseNotesForAnalysis(
      offenderIdentifier = offenderIdentifier,
      prisonCode = prisonCode,
      correlationId = correlationId,
    )

    verify(csipAssistConfig).isActivePrison(prisonCode)

    val caseNotesLookupRequestCaptor = argumentCaptor<CaseNotesLookupRequest>()
    verify(caseNotesService).getCaseNotes(caseNotesLookupRequestCaptor.capture(), any())

    assertThat(caseNotesLookupRequestCaptor.firstValue.offenderIdentifier).isEqualTo(offenderIdentifier)
    assertThat(caseNotesLookupRequestCaptor.firstValue.includeSensitive).isTrue()

    val requestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).queueRequest(requestCaptor.capture())

    assertThat(requestCaptor.firstValue.correlationId).isEqualTo(correlationId)
    assertThat(requestCaptor.firstValue.prompt.key).isEqualTo("case-note-analysis")
    assertThat(requestCaptor.firstValue.prompt.version).isEqualTo(1)
    assertThat(requestCaptor.firstValue.requestData).hasSize(1)
    assertThat(requestCaptor.firstValue.requestData.first().caseNoteText)
      .isEqualTo("Prisoner became agitated Amendment text one Amendment text two")
    assertThat(requestCaptor.firstValue.requestData.first().caseNoteId)
      .isEqualTo("f4ee95d0-49a4-46a2-a485-b8f26f089170")
    assertThat(requestCaptor.firstValue.validityIdentifier?.keyInInputData).isEqualTo("/case_note_id")
    assertThat(requestCaptor.firstValue.validityIdentifier?.keyInOutputData).isEqualTo("/case_note_id")
    verify(telemetryClient).trackMetric(
      "CaseNotesQueued",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "initial",
        "prisonCode" to prisonCode,
      ),
    )

    verify(telemetryClient).trackMetric(
      "InvestigationsProcessed",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "initial",
        "prisonCode" to prisonCode,
        "investigationId" to correlationId,
      ),
    )

    verify(jdaClient, never()).submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())
  }

  @Test
  fun `submitCaseNotesForAnalysis omits validityIdentifier when feature flag disabled`() {
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(caseNotesService.getCaseNotes(any(), any())).thenReturn(testCaseNotesResponse())

    serviceWithValidityIdentifierDisabled.submitCaseNotesForAnalysis(
      offenderIdentifier = offenderIdentifier,
      prisonCode = prisonCode,
      correlationId = correlationId,
    )

    val requestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).queueRequest(requestCaptor.capture())

    assertThat(requestCaptor.firstValue.validityIdentifier).isNull()
  }

  @Test
  fun `submitCaseNotesForAnalysis logs contextual failure and propagates exception`(output: CapturedOutput) {
    val failure = RuntimeException("queue unavailable")
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(caseNotesService.getCaseNotes(any(), any())).thenReturn(testCaseNotesResponse())
    doThrow(failure).`when`(jdaClient).queueRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())

    val thrown = assertThrows<RuntimeException> {
      service.submitCaseNotesForAnalysis(offenderIdentifier, prisonCode, correlationId)
    }

    assertThat(thrown).isSameAs(failure)
    assertThat(output.out).contains("Failed to submit case notes for JDA analysis for investigationId=$correlationId")
  }

  @Test
  fun `submitCaseNotesForAnalysis does nothing when no case notes are returned`() {
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(caseNotesService.getCaseNotes(any(), any())).thenReturn(
      CaseNotesResponse(
        content = emptyList(),
        hasCaseNotes = false,
        metadata = CaseNotesMetadata(
          totalElements = 0,
          page = 0,
          size = 0,
        ),
      ),
    )

    service.submitCaseNotesForAnalysis(
      offenderIdentifier = offenderIdentifier,
      prisonCode = prisonCode,
      correlationId = correlationId,
    )

    verify(caseNotesService).getCaseNotes(any(), any())
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `submitCaseNotesForAnalysis does nothing when feature flag disabled`() {
    serviceWithFeatureDisabled.submitCaseNotesForAnalysis(
      offenderIdentifier = offenderIdentifier,
      prisonCode = prisonCode,
      correlationId = correlationId,
    )

    verify(csipAssistConfig, never()).isActivePrison(any())
    verifyNoInteractions(caseNotesService)
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `submitCaseNotesForAnalysis does nothing when prison is not active`() {
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(false)

    service.submitCaseNotesForAnalysis(
      offenderIdentifier = offenderIdentifier,
      prisonCode = prisonCode,
      correlationId = correlationId,
    )

    verify(csipAssistConfig).isActivePrison(prisonCode)
    verifyNoInteractions(caseNotesService)
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `submitCaseNotesForReAnalysis returns response when feature enabled and prison active`() {
    val caseNote = testCaseNote(locationId = prisonCode)
    val response = testJdaRequestResponse()
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(caseNote)
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenReturn(response)

    val result = service.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    verify(caseNotesService).getCaseNote(offenderIdentifier, caseNoteId)
    verify(csipAssistConfig).isActivePrison(prisonCode)

    val requestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).submitRequest(requestCaptor.capture())

    assertThat(requestCaptor.firstValue.correlationId).isEqualTo(investigationId.toString())
    assertThat(requestCaptor.firstValue.prompt.key).isEqualTo("case-note-analysis")
    assertThat(requestCaptor.firstValue.prompt.version).isEqualTo(1)
    assertThat(requestCaptor.firstValue.requestData).hasSize(1)
    assertThat(requestCaptor.firstValue.requestData.first().caseNoteId).isEqualTo(caseNoteId.toString())
    assertThat(requestCaptor.firstValue.requestData.first().caseNoteText)
      .isEqualTo("Prisoner became agitated Amendment text one Amendment text two")
    assertThat(requestCaptor.firstValue.validityIdentifier?.keyInInputData).isEqualTo("/case_note_id")
    assertThat(requestCaptor.firstValue.validityIdentifier?.keyInOutputData).isEqualTo("/case_note_id")

    assertThat(result).isEqualTo(response)
    verify(telemetryClient).trackMetric(
      "CaseNotesQueued",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "reanalysis",
        "prisonCode" to prisonCode,
      ),
    )
    verify(telemetryClient).trackMetric(
      "InvestigationsProcessed",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "reanalysis",
        "prisonCode" to prisonCode,
        "investigationId" to investigationId.toString(),
      ),
    )
  }

  @Test
  fun `submitCaseNotesForReAnalysis omits validityIdentifier when feature flag disabled`() {
    val caseNote = testCaseNote(locationId = prisonCode)
    val response = testJdaRequestResponse()
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(caseNote)
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenReturn(response)

    serviceWithValidityIdentifierDisabled.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    val requestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).submitRequest(requestCaptor.capture())

    assertThat(requestCaptor.firstValue.validityIdentifier).isNull()
  }

  @Test
  fun `submitCaseNotesForReAnalysis logs contextual failure and propagates exception`(output: CapturedOutput) {
    val failure = RuntimeException("submit unavailable")
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(testCaseNote(prisonCode))
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenThrow(failure)

    val thrown = assertThrows<RuntimeException> {
      service.submitCaseNotesForReAnalysis(offenderIdentifier, investigationId, caseNoteId)
    }

    assertThat(thrown).isSameAs(failure)
    assertThat(output.out).contains(
      "Failed to submit case note for JDA re-analysis for investigationId=$investigationId, caseNoteId=$caseNoteId",
    )
    verify(jdaClient, never()).queueRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())
  }

  @Test
  fun `submitCaseNotesForReAnalysis falls back to queueRequest with the same request on a retryable gateway failure and does not rethrow`(
    output: CapturedOutput,
  ) {
    val caseNote = testCaseNote(locationId = prisonCode)
    val gatewayUnavailable = JdaAsyncFallbackException(
      errorMessage = "The AI gateway is temporarily unavailable",
      stage = "submission",
      httpStatus = HttpStatus.SERVICE_UNAVAILABLE,
    )
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(caseNote)
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenThrow(gatewayUnavailable)

    val result = service.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    assertThat(result).isNull()

    val submittedRequestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).submitRequest(submittedRequestCaptor.capture())

    val queuedRequestCaptor = argumentCaptor<JdaRequest<List<CaseNoteAnalysisItem>>>()
    verify(jdaClient).queueRequest(queuedRequestCaptor.capture())

    assertThat(queuedRequestCaptor.firstValue).isSameAs(submittedRequestCaptor.firstValue)

    assertThat(output.out).contains("JDA synchronous request failed with a retryable gateway error. Falling back to asynchronous submission.")
    assertThat(output.out).contains("JDA asynchronous fallback submission succeeded.")
    assertThat(output.out).contains("investigationId=$investigationId")
    assertThat(output.out).contains("correlationId=$investigationId")
    assertThat(output.out).contains("prisonerNumber=$offenderIdentifier")

    verify(telemetryClient).trackMetric(
      "CaseNotesQueued",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "reanalysis-fallback",
        "prisonCode" to prisonCode,
      ),
    )
    verify(telemetryClient).trackMetric(
      "InvestigationsProcessed",
      1.0,
      null,
      null,
      null,
      null,
      mapOf(
        "submissionType" to "reanalysis-fallback",
        "prisonCode" to prisonCode,
        "investigationId" to investigationId.toString(),
      ),
    )
  }

  @Test
  fun `submitCaseNotesForReAnalysis rethrows when fallback queueRequest also fails`(output: CapturedOutput) {
    val caseNote = testCaseNote(locationId = prisonCode)
    val gatewayUnavailable = JdaAsyncFallbackException(
      errorMessage = "The AI gateway is temporarily unavailable",
      stage = "submission",
      httpStatus = HttpStatus.SERVICE_UNAVAILABLE,
    )
    val fallbackFailure = RuntimeException("queue unavailable too")
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(caseNote)
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenThrow(gatewayUnavailable)
    doThrow(fallbackFailure).`when`(jdaClient).queueRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())

    val thrown = assertThrows<RuntimeException> {
      service.submitCaseNotesForReAnalysis(offenderIdentifier, investigationId, caseNoteId)
    }

    assertThat(thrown).isSameAs(fallbackFailure)
    assertThat(output.out).contains("JDA asynchronous fallback submission failed.")
    verify(jdaClient).submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())
    verify(jdaClient).queueRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())
  }

  @Test
  fun `submitCaseNotesForReAnalysis does not fall back for non-retryable JDA errors`(output: CapturedOutput) {
    val caseNote = testCaseNote(locationId = prisonCode)
    val otherJdaFailure = JdaException(
      errorCode = "VALIDATION_ERROR",
      errorMessage = "The request payload was invalid",
      stage = "validation",
      httpStatus = HttpStatus.BAD_REQUEST,
    )
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(caseNote)
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(true)
    whenever(jdaClient.submitRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())).thenThrow(otherJdaFailure)

    val thrown = assertThrows<RuntimeException> {
      service.submitCaseNotesForReAnalysis(offenderIdentifier, investigationId, caseNoteId)
    }

    assertThat(thrown).isSameAs(otherJdaFailure)
    assertThat(output.out).doesNotContain("Falling back to asynchronous submission")
    verify(jdaClient, never()).queueRequest(any<JdaRequest<List<CaseNoteAnalysisItem>>>())
  }

  @Test
  fun `submitCaseNotesForReAnalysis returns null when feature flag disabled`() {
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(testCaseNote(locationId = prisonCode))

    val result = serviceWithFeatureDisabled.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    assertThat(result).isNull()
    verify(caseNotesService).getCaseNote(offenderIdentifier, caseNoteId)
    verify(csipAssistConfig, never()).isActivePrison(any())
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `submitCaseNotesForReAnalysis returns null when prison is not active`() {
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(testCaseNote(locationId = prisonCode))
    whenever(csipAssistConfig.isActivePrison(prisonCode)).thenReturn(false)

    val result = service.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    assertThat(result).isNull()
    verify(caseNotesService).getCaseNote(offenderIdentifier, caseNoteId)
    verify(csipAssistConfig).isActivePrison(prisonCode)
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `submitCaseNotesForReAnalysis returns null when case note retrieval fails`() {
    whenever(caseNotesService.getCaseNote(offenderIdentifier, caseNoteId)).thenReturn(null)

    val result = service.submitCaseNotesForReAnalysis(
      offenderIdentifier = offenderIdentifier,
      investigationId = investigationId,
      caseNoteId = caseNoteId,
    )

    assertThat(result).isNull()
    verify(caseNotesService).getCaseNote(offenderIdentifier, caseNoteId)
    verifyNoInteractions(csipAssistConfig)
    verifyNoInteractions(jdaClient)
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue delegates to client`() {
    val response = JdaDequeueResponse(
      requestId = UUID.randomUUID(),
      correlationId = UUID.randomUUID(),
      receiptId = "receipt-${UUID.randomUUID()}",
      prompt = JdaPrompt(
        key = "case-note-analysis",
        version = 1,
      ),
      status = JdaDequeueResponseStatus.SUCCEEDED,
      responseData = listOf(
        JdaDequeueResponseData(
          caseNoteId = UUID.randomUUID(),
          justifyingSpans = listOf(
            JustifyingSpan(
              text = "annotated text",
              justifies = BehaviourType.RISKS_AND_TRIGGERS,
            ),
          ),
        ),
      ),
      metaData = JdaDequeueResponseMetadata(
        requestType = JdaRequestType.ASYNC,
        completedAt = LocalDateTime.now(),
        completionMs = 100,
      ),
    )
    whenever(jdaClient.getCaseNoteAnnotationsFromQueue()).thenReturn(response)

    val result = service.getCaseNoteAnnotationsFromQueue()

    assertThat(result).isEqualTo(response)
    verify(jdaClient).getCaseNoteAnnotationsFromQueue()
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue logs failure and propagates exception`(output: CapturedOutput) {
    val failure = RuntimeException("dequeue unavailable")
    whenever(jdaClient.getCaseNoteAnnotationsFromQueue()).thenThrow(failure)

    val thrown = assertThrows<RuntimeException> {
      service.getCaseNoteAnnotationsFromQueue()
    }

    assertThat(thrown).isSameAs(failure)
    assertThat(output.out).contains("Failed to retrieve JDA analysis results from queue")
  }

  private fun testCaseNotesResponse(
    caseNote: CaseNote = testCaseNote(),
  ) = CaseNotesResponse(
    content = listOf(caseNote),
    hasCaseNotes = true,
    metadata = CaseNotesMetadata(
      totalElements = 1,
      page = 0,
      size = 1,
    ),
  )

  private fun testCaseNote(
    locationId: String = "MDI",
  ) = CaseNote(
    caseNoteId = caseNoteId,
    offenderIdentifier = "A1234AA",
    type = "GEN",
    typeDescription = "General",
    subType = "OBS",
    subTypeDescription = "Observation",
    creationDateTime = LocalDateTime.now(),
    occurrenceDateTime = LocalDateTime.now(),
    authorName = "Test User",
    authorUserId = "USER1",
    authorUsername = "testuser",
    text = "Prisoner became agitated",
    locationId = locationId,
    sensitive = false,
    amendments = listOf(
      CaseNoteAmendment(
        creationDateTime = LocalDateTime.now(),
        authorUserName = "amender.username",
        authorName = "Amender Name",
        authorUserId = "USER2",
        additionalNoteText = "Amendment text one",
        id = UUID.randomUUID(),
      ),
      CaseNoteAmendment(
        creationDateTime = LocalDateTime.now(),
        authorUserName = "amender.username",
        authorName = "Amender Name",
        authorUserId = "USER2",
        additionalNoteText = "Amendment text two",
        id = UUID.randomUUID(),
      ),
    ),
  )

  private fun testJdaRequestResponse() = JdaRequestResponse(
    requestId = UUID.randomUUID(),
    correlationId = investigationId,
    prompt = JdaPrompt(
      key = "case-note-analysis",
      version = 1,
    ),
    status = JdaRequestStatus.SUCCEEDED,
    responseData = listOf(
      JdaDequeueResponseData(
        caseNoteId = caseNoteId,
        justifyingSpans = listOf(
          JustifyingSpan(
            text = "annotated text",
            justifies = BehaviourType.RISKS_AND_TRIGGERS,
          ),
        ),
      ),
    ),
    metaData = JdaMetadata(
      requestType = JdaRequestType.SYNC,
      submittedAt = OffsetDateTime.now(),
    ),
  )
}
