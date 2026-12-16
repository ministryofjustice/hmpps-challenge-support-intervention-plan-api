package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes
import com.fasterxml.jackson.annotation.JsonFormat
import com.microsoft.applicationinsights.TelemetryClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.bodyToMono
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.retryIdempotentRequestOnTransientException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.DownstreamServiceException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.CaseNoteAnalysisItem
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaPrompt
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.ValidityIdentifier
import java.time.LocalDateTime
import java.util.UUID

@Component
class CaseNotesClient(
  @Qualifier("caseNotesWebClient") private val webClient: WebClient,
  private val telemetryClient: TelemetryClient,
) {
  fun getCaseNotes(
    offenderIdentifier: String,
    request: CaseNotesRequest,
    correlationId: String? = null,
  ): CaseNotesResponse = try {
    webClient
      .post()
      .uri("/search/case-notes/{offenderIdentifier}", offenderIdentifier)
      .contentType(MediaType.APPLICATION_JSON)
      .accept(MediaType.APPLICATION_JSON)
      .bodyValue(request)
      .exchangeToMono { res ->
        when (res.statusCode()) {
          HttpStatus.OK -> res.bodyToMono<CaseNotesResponse>()
          else -> res.createError()
        }
      }
      .retryIdempotentRequestOnTransientException()
      .block()!!
  } catch (e: Exception) {
    telemetryClient.trackEvent(
      "GetCaseNoteFailed",
      trackGetCaseNoteFailureDimensions(
        offenderIdentifier = offenderIdentifier,
        correlationId = correlationId,
      ),
      mapOf(),
    )
    throw DownstreamServiceException("Get case notes request failed", e)
  }

  fun getCaseNote(
    personIdentifier: String,
    caseNoteIdentifier: UUID,
    correlationId: String? = null,
  ): CaseNote = try {
    webClient
      .get()
      .uri("/case-notes/{personIdentifier}/{caseNoteIdentifier}", personIdentifier, caseNoteIdentifier)
      .accept(MediaType.APPLICATION_JSON)
      .exchangeToMono { res ->
        when (res.statusCode()) {
          HttpStatus.OK -> res.bodyToMono<CaseNote>()
          else -> res.createError()
        }
      }
      .retryIdempotentRequestOnTransientException()
      .block()!!
  } catch (e: Exception) {
    telemetryClient.trackEvent(
      "GetCaseNoteFailed",
      trackGetCaseNoteFailureDimensions(
        personIdentifier = personIdentifier,
        caseNoteId = caseNoteIdentifier.toString(),
        correlationId = correlationId,
      ),
      mapOf(),
    )
    throw DownstreamServiceException("Get case note request failed", e)
  }

  private fun trackGetCaseNoteFailureDimensions(
    offenderIdentifier: String? = null,
    personIdentifier: String? = null,
    caseNoteId: String? = null,
    correlationId: String? = null,
  ): Map<String, String> = buildMap {
    offenderIdentifier?.let { put("offenderIdentifier", it) }
    personIdentifier?.let { put("personIdentifier", it) }
    caseNoteId?.let { put("caseNoteId", it) }
    correlationId?.let { put("correlationId", it) }
  }
}

data class CaseNotesRequest(
  val includeSensitive: Boolean,
  val typeSubTypes: List<CaseNotesTypeSubType>?,
  @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss'Z'")
  val occurredFrom: LocalDateTime,
  @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss'Z'")
  val occurredTo: LocalDateTime,
  val page: Int,
  val size: Int,
  val sort: String,
)

data class CaseNotesTypeSubType(
  val type: String,
  val subTypes: List<String>,
)

data class CaseNotesResponse(
  val content: List<CaseNote>,
  val hasCaseNotes: Boolean,
  val metadata: CaseNotesMetadata,
)

data class CaseNotesMetadata(
  val totalElements: Int,
  val page: Int,
  val size: Int,
)

data class CaseNote(
  val caseNoteId: UUID,
  val offenderIdentifier: String,
  val type: String,
  val typeDescription: String,
  val subType: String,
  val subTypeDescription: String,
  val creationDateTime: LocalDateTime,
  val occurrenceDateTime: LocalDateTime,
  val authorName: String,
  val authorUserId: String,
  val authorUsername: String,
  val text: String,
  val locationId: String,
  val sensitive: Boolean,
  val amendments: List<CaseNoteAmendment>,
)

data class CaseNoteAmendment(
  val creationDateTime: LocalDateTime,
  val authorUserName: String,
  val authorName: String,
  val authorUserId: String?,
  val additionalNoteText: String,
  val id: UUID,
)

fun CaseNote.toCaseNoteAnalysisItem(caseNoteText: String = text) = CaseNoteAnalysisItem(
  caseNoteId = caseNoteId.toString(),
  caseNoteText = caseNoteText,
)

fun CaseNotesResponse.toJdaRequest(
  correlationId: String,
  promptKey: String,
  promptVersion: Int,
  includeValidityIdentifier: Boolean = false,
): JdaRequest<List<CaseNoteAnalysisItem>> = content.toJdaRequest(correlationId, promptKey, promptVersion, includeValidityIdentifier)

fun List<CaseNote>.toJdaRequest(
  correlationId: String,
  promptKey: String,
  promptVersion: Int,
  includeValidityIdentifier: Boolean = false,
): JdaRequest<List<CaseNoteAnalysisItem>> = JdaRequest(
  correlationId = correlationId,
  prompt = JdaPrompt(
    key = promptKey,
    version = promptVersion,
  ),
  requestData = map { caseNote ->
    caseNote.toCaseNoteAnalysisItem(caseNote.toJdaCaseNoteText())
  },
  validityIdentifier = if (includeValidityIdentifier) ValidityIdentifier.CASE_NOTE_ID else null,
)

private fun CaseNote.toJdaCaseNoteText(): String = (
  listOf(text.trim()) + amendments
    .map { it.additionalNoteText.trim() }
    .filter { it.isNotBlank() }
  ).filter { it.isNotBlank() }
  .joinToString(separator = " ")
