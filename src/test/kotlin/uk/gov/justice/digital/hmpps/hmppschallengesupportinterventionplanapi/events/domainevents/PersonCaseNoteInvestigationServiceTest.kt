package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.events.domainevents

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CsipRecord
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CsipRecordRepository
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.CsipStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.ReferenceDataType
import java.util.UUID

class PersonCaseNoteInvestigationServiceTest {
  private val csipRecordRepository = mock<CsipRecordRepository>()
  private val service = PersonCaseNoteInvestigationService(csipRecordRepository)

  @Test
  fun `returns no investigations when the pending query is empty`() {
    whenever(csipRecordRepository.findByPrisonNumberAndStatus("A1234BC", ReferenceDataType.STATUS, CsipStatus.INVESTIGATION_PENDING.name))
      .thenReturn(emptyList())

    val result = service.findPendingInvestigations("A1234BC")

    assertThat(result.eligibleInvestigationIds).isEmpty()
    verify(csipRecordRepository).findByPrisonNumberAndStatus("A1234BC", ReferenceDataType.STATUS, CsipStatus.INVESTIGATION_PENDING.name)
  }

  @Test
  fun `returns investigation ids from the pending query`() {
    val first = mock<CsipRecord>()
    val second = mock<CsipRecord>()
    val firstId = UUID.randomUUID()
    val secondId = UUID.randomUUID()
    whenever(first.id).thenReturn(firstId)
    whenever(second.id).thenReturn(secondId)
    whenever(csipRecordRepository.findByPrisonNumberAndStatus("A1234BC", ReferenceDataType.STATUS, CsipStatus.INVESTIGATION_PENDING.name))
      .thenReturn(listOf(first, second))

    assertThat(service.findPendingInvestigations("A1234BC").eligibleInvestigationIds).containsExactly(firstId, secondId)
  }
}
