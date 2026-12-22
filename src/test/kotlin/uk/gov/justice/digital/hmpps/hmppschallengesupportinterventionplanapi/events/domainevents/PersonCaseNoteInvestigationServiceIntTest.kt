package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.events.domainevents

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.ReferenceDataType
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.utils.EntityGenerator.generateCsipRecord

class PersonCaseNoteInvestigationServiceIntTest : IntegrationTestBase() {
  @Autowired
  lateinit var service: PersonCaseNoteInvestigationService

  @Test
  fun `returns only pending investigations for the requested prisoner`() {
    val pending = dataSetup(generateCsipRecord()) { record ->
      record.withCompletedReferral()
      requireNotNull(record.referral)
        .withSaferCustodyScreeningOutcome(outcome = givenReferenceData(ReferenceDataType.SCREENING_OUTCOME_TYPE, "OPE"))
      record
    }
    val nonPending = dataSetup(generateCsipRecord(personSummary = pending.personSummary)) { record ->
      record.withCompletedReferral()
      requireNotNull(record.referral)
        .withSaferCustodyScreeningOutcome(outcome = givenReferenceData(ReferenceDataType.SCREENING_OUTCOME_TYPE, "OPE"))
        .withInvestigation()
      record
    }
    val otherPrisoner = dataSetup(generateCsipRecord()) { record ->
      record.withCompletedReferral()
      requireNotNull(record.referral)
        .withSaferCustodyScreeningOutcome(outcome = givenReferenceData(ReferenceDataType.SCREENING_OUTCOME_TYPE, "OPE"))
      record
    }

    val result = service.findPendingInvestigations(pending.prisonNumber)

    assertThat(result.eligibleInvestigationIds)
      .contains(pending.id)
      .doesNotContain(nonPending.id, otherPrisoner.id)
  }
}
