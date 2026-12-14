package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model

import io.swagger.v3.oas.annotations.media.Schema
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.BehaviourType
import java.time.LocalDateTime
import java.util.UUID

@Schema(description = "Suggested case notes response")
data class SuggestedCaseNotesResponse(
  val prisonerNumber: String,
  val behaviourType: BehaviourType,
  val sortField: String,
  val sortOrder: String,
  val suggestedCaseNotes: List<SuggestedCaseNote>,
)

@Schema(description = "A single suggested case note")
data class SuggestedCaseNote(
  val relevance: String,
  val caseNoteId: UUID,
  val createdAt: LocalDateTime,
  val createdBy: String,
  val annotatedCaseNote: String,
  val amendments: List<SuggestedCaseNoteAmendment> = emptyList(),
)

@Schema(description = "A single case-note amendment included in the suggested case note output")
data class SuggestedCaseNoteAmendment(
  val createdAt: LocalDateTime,
  val authorName: String,
  val annotatedText: String,
)
