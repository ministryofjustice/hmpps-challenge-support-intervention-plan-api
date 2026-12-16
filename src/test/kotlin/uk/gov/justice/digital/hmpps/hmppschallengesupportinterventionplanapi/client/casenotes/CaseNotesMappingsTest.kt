package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.casenotes

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jsonMapper
import java.time.LocalDateTime
import java.util.UUID

class CaseNotesMappingsTest {

  private val jsonMapper = jsonMapper()

  @Test
  fun `should map case note to analysis item`() {
    val caseNote = testCaseNote()

    val result = caseNote.toCaseNoteAnalysisItem()

    assertThat(result.caseNoteId)
      .isEqualTo(caseNote.caseNoteId.toString())

    assertThat(result.caseNoteText)
      .isEqualTo(caseNote.text)
  }

  @Test
  fun `should create jda request with version 0`() {
    val caseNote = testCaseNote()

    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0)

    assertThat(result.correlationId)
      .isEqualTo("referral-id")

    assertThat(result.prompt.key)
      .isEqualTo("case-note-analysis")

    assertThat(result.prompt.version)
      .isEqualTo(0)

    val requestData = result.requestData

    assertThat(requestData)
      .hasSize(1)

    assertThat(requestData.first().caseNoteId)
      .isEqualTo(caseNote.caseNoteId.toString())

    assertThat(requestData.first().caseNoteText)
      .isEqualTo(EXPECTED_ANALYSIS_TEXT)
  }

  @Test
  fun `should create jda request with version greater than 0`() {
    val caseNote = testCaseNote()

    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 3)

    assertThat(result.prompt.version)
      .isEqualTo(3)
  }

  @Test
  fun `should serialize jda request omitting version when 0`() {
    val caseNote = testCaseNote()

    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0)

    val jsonNode = jsonMapper.readTree(
      jsonMapper.writeValueAsString(result),
    )

    assertThat(jsonNode["correlationId"].asText())
      .isEqualTo("referral-id")

    assertThat(jsonNode["prompt"]["key"].asText())
      .isEqualTo("case-note-analysis")

    assertThat(jsonNode["prompt"].has("version"))
      .isFalse()

    assertThat(jsonNode["requestData"].isArray)
      .isTrue()

    assertThat(jsonNode["requestData"].size())
      .isEqualTo(1)

    assertThat(jsonNode["requestData"][0]["case_note_id"].asText())
      .isEqualTo(caseNote.caseNoteId.toString())

    assertThat(jsonNode["requestData"][0]["case_note_text"].asText())
      .isEqualTo(EXPECTED_ANALYSIS_TEXT)

    assertThat(jsonNode["requestData"][0].has("caseNotes"))
      .isFalse()
  }

  @Test
  fun `should serialize jda request including version when greater than 0`() {
    val caseNote = testCaseNote()

    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 3)

    val jsonNode = jsonMapper.readTree(
      jsonMapper.writeValueAsString(result),
    )

    assertThat(jsonNode["correlationId"].asText())
      .isEqualTo("referral-id")

    assertThat(jsonNode["prompt"]["key"].asText())
      .isEqualTo("case-note-analysis")

    assertThat(jsonNode["prompt"].has("version"))
      .isTrue()

    assertThat(jsonNode["prompt"]["version"].asInt())
      .isEqualTo(3)

    assertThat(jsonNode["requestData"].isArray)
      .isTrue()

    assertThat(jsonNode["requestData"].size())
      .isEqualTo(1)

    assertThat(jsonNode["requestData"][0]["case_note_id"].asText())
      .isEqualTo(caseNote.caseNoteId.toString())

    assertThat(jsonNode["requestData"][0]["case_note_text"].asText())
      .isEqualTo(EXPECTED_ANALYSIS_TEXT)
  }

  @Test
  fun `print actual json serialization for version 0 and version 3`() {
    val caseNote = testCaseNote()
    val response = testCaseNotesResponse(caseNote)

    // Version 0 - should omit version field
    val resultVersion0 = response.toJdaRequest("referral-id", "case-note-analysis", 0)
    val jsonVersion0 = jsonMapper.writerWithDefaultPrettyPrinter()
      .writeValueAsString(resultVersion0)

    // Version 3 - should include version field
    val resultVersion3 = response.toJdaRequest("referral-id", "case-note-analysis", 3)
    val jsonVersion3 = jsonMapper.writerWithDefaultPrettyPrinter()
      .writeValueAsString(resultVersion3)

    // Verify the assertions
    assertThat(jsonMapper.readTree(jsonVersion0)["prompt"].has("version")).isFalse()
    assertThat(jsonMapper.readTree(jsonVersion3)["prompt"]["version"].asInt()).isEqualTo(3)
  }

  @Test
  fun `should omit validityIdentifier from jda request by default`() {
    val caseNote = testCaseNote()
    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0)

    assertThat(result.validityIdentifier).isNull()
  }

  @Test
  fun `should populate validityIdentifier on jda request when enabled`() {
    val caseNote = testCaseNote()
    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0, includeValidityIdentifier = true)

    assertThat(result.validityIdentifier?.keyInInputData).isEqualTo("/case_note_id")
    assertThat(result.validityIdentifier?.keyInOutputData).isEqualTo("/case_note_id")
  }

  @Test
  fun `should serialize jda request omitting validityIdentifier when disabled`() {
    val caseNote = testCaseNote()
    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0)

    val jsonNode = jsonMapper.readTree(
      jsonMapper.writeValueAsString(result),
    )

    assertThat(jsonNode.has("validityIdentifier")).isFalse()
  }

  @Test
  fun `should serialize validityIdentifier on jda request when enabled`() {
    val caseNote = testCaseNote()
    val response = testCaseNotesResponse(caseNote)

    val result = response.toJdaRequest("referral-id", "case-note-analysis", 0, includeValidityIdentifier = true)

    val jsonNode = jsonMapper.readTree(
      jsonMapper.writeValueAsString(result),
    )

    assertThat(jsonNode["validityIdentifier"]["keyInInputData"].asText()).isEqualTo("/case_note_id")
    assertThat(jsonNode["validityIdentifier"]["keyInOutputData"].asText()).isEqualTo("/case_note_id")
  }

  @Test
  fun `should omit validityIdentifier from list-based jda request by default`() {
    val caseNote = testCaseNote()

    val result = listOf(caseNote).toJdaRequest("referral-id", "case-note-analysis", 0)

    assertThat(result.validityIdentifier).isNull()
  }

  @Test
  fun `should populate validityIdentifier on list-based jda request when enabled`() {
    val caseNote = testCaseNote()

    val result = listOf(caseNote).toJdaRequest("referral-id", "case-note-analysis", 0, includeValidityIdentifier = true)

    assertThat(result.validityIdentifier?.keyInInputData).isEqualTo("/case_note_id")
    assertThat(result.validityIdentifier?.keyInOutputData).isEqualTo("/case_note_id")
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

  private fun testCaseNote() = CaseNote(
    caseNoteId = UUID.randomUUID(),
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
    locationId = "MDI",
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

  private companion object {
    const val EXPECTED_ANALYSIS_TEXT = "Prisoner became agitated Amendment text one Amendment text two"
  }
}
