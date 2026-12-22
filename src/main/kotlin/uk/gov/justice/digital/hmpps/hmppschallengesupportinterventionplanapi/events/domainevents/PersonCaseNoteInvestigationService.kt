package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.events.domainevents

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CsipRecordRepository
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.CsipStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.ReferenceDataType
import java.util.UUID

@Service
@Transactional(readOnly = true)
class PersonCaseNoteInvestigationService(
  private val csipRecordRepository: CsipRecordRepository,
) {
  private companion object {
    private val log: Logger = LoggerFactory.getLogger(this::class.java)
  }

  fun findPendingInvestigations(prisonerNumber: String): PersonCaseNoteInvestigationResolution {
    val records = csipRecordRepository.findByPrisonNumberAndStatus(
      prisonerNumber,
      ReferenceDataType.STATUS,
      CsipStatus.INVESTIGATION_PENDING.name,
    )
    val eligibleInvestigationIds = records.map { it.id }
    log.info("Found {} eligible investigations for prisoner number {}: {}", records.size, prisonerNumber, eligibleInvestigationIds)
    return PersonCaseNoteInvestigationResolution(eligibleInvestigationIds)
  }
}

data class PersonCaseNoteInvestigationResolution(
  val eligibleInvestigationIds: List<UUID>,
)
