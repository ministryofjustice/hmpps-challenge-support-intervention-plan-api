package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda

data class ValidityIdentifier(
  val keyInInputData: String,
  val keyInOutputData: String,
) {
  companion object {
    val CASE_NOTE_ID = ValidityIdentifier(
      keyInInputData = "/case_note_id",
      keyInOutputData = "/case_note_id",
    )
  }
}
