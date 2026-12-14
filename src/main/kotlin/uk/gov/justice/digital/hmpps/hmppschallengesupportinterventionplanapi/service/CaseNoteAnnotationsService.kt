package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.service

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CaseNoteAnalysed
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CaseNoteAnalysedRepository
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CaseNoteAnnotation
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.CaseNoteAnnotationRepository
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.domain.newUuid
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.BehaviourType
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.CaseNoteAnnotationSummary
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.CaseNoteWithAnnotations
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.SuggestedCaseNote
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.SuggestedCaseNoteAmendment
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.SuggestedCaseNotesResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponseData
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaPrompt
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.request.SuggestedCaseNotesRequest
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Service
class CaseNoteAnnotationsService(
  private val caseNotesService: CaseNotesService,
  private val jdaService: JdaService,
  private val caseNoteAnalysedRepository: CaseNoteAnalysedRepository,
  private val caseNoteAnnotationRepository: CaseNoteAnnotationRepository,
  private val jdbcTemplate: NamedParameterJdbcTemplate,
  private val personSummaryService: PersonSummaryService,
  private val csipRecordService: CsipRecordService,
  private val userService: UserService,
  @Value("\${case-note-annotations.max-processing-duration:30s}")
  private val maxProcessingDuration: Duration,
  private val transactionTemplate: TransactionTemplate,
) {

  private companion object {
    private val log: Logger = LoggerFactory.getLogger(this::class.java)
    const val CREATED_DATE = "createdDate"
    const val LAST_AMENDED_DATE = "lastAmendedDate"
    private val SENSITIVE_CASE_NOTE_ROLES = setOf(
      "POM",
      "VIEW_SENSITIVE_CASE_NOTES",
      "ADD_SENSITIVE_CASE_NOTES",
      "ROLE_POM",
      "ROLE_VIEW_SENSITIVE_CASE_NOTES",
      "ROLE_ADD_SENSITIVE_CASE_NOTES",
    )
  }

  fun processQueuedCaseNoteAnnotations() {
    val response = jdaService.getCaseNoteAnnotationsFromQueue()
    if (response != null) {
      log.info("Received message from queue: requestId=${response.requestId}, receiptId=${response.receiptId}")
      persistAnnotationsFromDequeue(response)
    } else {
      log.debug("No messages in queue")
    }
  }

  @Transactional
  fun deleteCaseNote(caseNoteId: UUID, investigationIds: Set<UUID>): Boolean {
    if (!caseNoteAnalysedRepository.existsByCaseNoteIdAndInvestigationIdIn(caseNoteId, investigationIds)) {
      log.info(
        "Domain event received following deletion of caseNoteId={}: no pending investigations have analysis for this case note, so nothing to delete",
        caseNoteId,
      )
      return false
    }

    caseNoteAnnotationRepository.deleteByCaseNoteIdAndInvestigationIdIn(caseNoteId, investigationIds)
    caseNoteAnalysedRepository.deleteByCaseNoteIdAndInvestigationIdIn(caseNoteId, investigationIds)
    log.info("Domain event received following deletion of caseNoteId={}: deleted JDA analysis and annotations for pending investigations {}", caseNoteId, investigationIds)
    return true
  }

  @Transactional
  fun persistSynchronousAnnotations(
    response: JdaRequestResponse,
    prisonerNumber: String,
  ) {
    logMissingIdentifiers(
      missingIdentifiers = response.missingIdentifiers,
      prisonerNumber = prisonerNumber,
      investigationId = response.correlationId,
      correlationId = response.correlationId,
    )
    try {
      response.responseData.orEmpty().forEach { caseNoteData ->
        persistSnapshot(
          responseData = caseNoteData,
          requestId = response.requestId,
          investigationId = response.correlationId,
          prompt = response.prompt,
          prisonerNumber = prisonerNumber,
        )
      }
    } catch (e: Exception) {
      log.error("Failed to persist case note annotations from synchronous JDA response {}", response.requestId, e)
      throw e
    }
  }

  fun buildSuggestedCaseNotes(
    prisonerNumber: String,
    referralId: UUID,
    request: SuggestedCaseNotesRequest,
    userName: String,
  ): SuggestedCaseNotesResponse {
    validatePrisonerExists(prisonerNumber)
    log.info("Building suggested case notes for prisoner {} and referral {} by user {}", prisonerNumber, referralId, userName)
    val userRoles = userService.getUserRoles(userName)
    val canViewSensitiveCaseNotes = userRoles
      .map { it.trim().uppercase().removePrefix("ROLE_") }
      .any { it in SENSITIVE_CASE_NOTE_ROLES }

    val sortOrder = request.sortOrder.trim().lowercase()
    val appliedSortOrder = if (sortOrder == "asc") "asc" else "desc"
    val sortField = normalizeSortField(request.sortField)
    val suggestedCaseNotes = getCaseNotesWithAnnotations(prisonerNumber, request.behaviourType, referralId)
      .filter { caseNoteWithAnnotations ->
        !caseNoteWithAnnotations.caseNote.sensitive || canViewSensitiveCaseNotes
      }
      .sortedWith(caseNotesComparator(sortField, appliedSortOrder))
      .map { caseNoteWithAnnotations ->
        SuggestedCaseNote(
          relevance = caseNoteWithAnnotations.relevanceScore.toRelevance(),
          caseNoteId = caseNoteWithAnnotations.caseNote.caseNoteId,
          createdAt = caseNoteWithAnnotations.caseNote.creationDateTime,
          createdBy = caseNoteWithAnnotations.caseNote.authorName,
          annotatedCaseNote = composeCaseNoteAnnotation(caseNoteWithAnnotations, appliedSortOrder),
          amendments = composeAmendmentAnnotations(caseNoteWithAnnotations),
        )
      }

    return SuggestedCaseNotesResponse(
      prisonerNumber = prisonerNumber,
      behaviourType = request.behaviourType,
      sortField = sortField,
      sortOrder = appliedSortOrder,
      suggestedCaseNotes = suggestedCaseNotes,
    )
  }

  fun getCaseNotesWithAnnotations(
    prisonerNumber: String,
    behaviourType: BehaviourType,
    referralId: UUID,
  ): List<CaseNoteWithAnnotations> {
    val analysedCaseNotes = caseNoteAnalysedRepository
      .findByPrisonerNumberAndInvestigationId(prisonerNumber, referralId)
      .filter { behaviourTypeRelevant(it, behaviourType) }
      .groupBy { it.caseNoteId }

    if (analysedCaseNotes.isEmpty()) return emptyList()

    val analysedCaseNoteIds = analysedCaseNotes.values.flatten().map { it.id }
    val caseNoteAnnotations = caseNoteAnnotationRepository
      .findByCaseNotesAnalysedIdInAndBehaviourType(analysedCaseNoteIds, behaviourType)
      .groupBy { it.caseNoteId }

    return analysedCaseNotes.keys.mapNotNull { caseNoteId ->
      val relevanceScore = analysedCaseNotes[caseNoteId].orEmpty().maxOfOrNull { it.relevancyFor(behaviourType) } ?: 0
      val caseNote = caseNotesService.getCaseNote(prisonerNumber, caseNoteId)
        ?: return@mapNotNull null

      CaseNoteWithAnnotations(
        caseNote = caseNote,
        annotations = caseNoteAnnotations[caseNoteId].orEmpty().map { it.toSummary() },
        relevanceScore = relevanceScore,
      )
    }
  }

  fun composeCaseNoteAnnotation(
    caseNoteWithAnnotations: CaseNoteWithAnnotations,
    sortOrder: String = "desc",
  ): String {
    val annotationTexts = caseNoteWithAnnotations.annotations
      .sortedWith(annotationComparator(sortOrder))
      .mapNotNull { it.annotatedText }
      .filter { it.isNotBlank() }

    return highlightAnnotationMatches(caseNoteWithAnnotations.caseNote.text, annotationTexts)
  }

  internal fun persistAnnotationsFromDequeue(initialResponse: JdaDequeueResponse?) {
    val start = Instant.now()
    var response = initialResponse
    var acknowledgedMessageCount = 0
    var processedResponseDataCount = 0
    var totalResponseDataCount = 0

    while (response != null) {
      val messageReceiptId = response.receiptId
      val messageRequestId = response.requestId

      try {
        val prisonerNumber =
          csipRecordService.retrieveCsipRecord(response.correlationId).prisonNumber
        val responseData = response.responseData.orEmpty()
        totalResponseDataCount += responseData.size

        logMissingIdentifiers(
          missingIdentifiers = response.missingIdentifiers,
          prisonerNumber = prisonerNumber,
          investigationId = response.correlationId,
          correlationId = response.correlationId,
        )

        val processedCaseNotesInThisResponse = persistResponseData(
          responseData = responseData,
          requestId = response.requestId,
          investigationId = response.correlationId,
          prompt = response.prompt,
          prisonerNumber = prisonerNumber,
          timeoutReached = { Duration.between(start, Instant.now()) >= maxProcessingDuration },
        )
        processedResponseDataCount += processedCaseNotesInThisResponse

        if (processedCaseNotesInThisResponse < responseData.size) {
          log.info(timeoutProgressMessage(processedResponseDataCount, totalResponseDataCount))
          break
        }

        acknowledgeMessage(messageReceiptId, messageRequestId) {
          acknowledgedMessageCount++

          log.info(
            "Acknowledged queue message: requestId={}, receiptId={}",
            messageRequestId,
            messageReceiptId,
          )
        }
      } catch (e: Exception) {
        log.error(
          "Failed to process message: requestId=${response.requestId}, receiptId=$messageReceiptId - " +
            "${e.message}. Message will be retried.",
          e,
        )
        throw e
      }

      if (Duration.between(start, Instant.now()) >= maxProcessingDuration) {
        log.info(timeoutProgressMessage(processedResponseDataCount, totalResponseDataCount))
        break
      }

      response = jdaService.getCaseNoteAnnotationsFromQueue()
    }

    if (acknowledgedMessageCount > 0) {
      log.info("Processing complete: $acknowledgedMessageCount messages acknowledged and deleted from queue")
    }
  }

  private fun validatePrisonerExists(prisonerNumber: String) {
    personSummaryService.validatePrisoner(prisonerNumber)
  }

  private fun logMissingIdentifiers(
    missingIdentifiers: List<String>?,
    prisonerNumber: String?,
    investigationId: UUID,
    correlationId: UUID,
  ) {
    if (!missingIdentifiers.isNullOrEmpty()) {
      log.warn(
        "JDA response contained missing identifiers. prisonerNumber={}, investigationId={}, correlationId={}, missingIdentifiers={}",
        prisonerNumber,
        investigationId,
        correlationId,
        missingIdentifiers,
      )
    }
  }

  private fun acknowledgeMessage(
    messageReceiptId: String,
    messageRequestId: UUID,
    onSuccess: () -> Unit,
  ) {
    try {
      jdaService.acknowledgeCaseNoteAnnotationsMessage(messageReceiptId)
      onSuccess()
    } catch (e: Exception) {
      log.error(
        "Failed to acknowledge message: requestId=$messageRequestId, receiptId=$messageReceiptId",
        e,
      )
      // Message remains in queue if acknowledgement fails - will be retried
    }
  }

  private fun composeAmendmentAnnotations(caseNoteWithAnnotations: CaseNoteWithAnnotations): List<SuggestedCaseNoteAmendment> {
    if (caseNoteWithAnnotations.caseNote.amendments.isEmpty()) return emptyList()

    val annotationTexts = caseNoteWithAnnotations.annotations
      .sortedWith(annotationComparator("desc"))
      .mapNotNull { it.annotatedText }
      .filter { it.isNotBlank() }

    return caseNoteWithAnnotations.caseNote.amendments
      .sortedByDescending { it.creationDateTime }
      .map { amendment ->
        SuggestedCaseNoteAmendment(
          createdAt = amendment.creationDateTime,
          authorName = amendment.authorName,
          annotatedText = highlightAnnotationMatches(amendment.additionalNoteText, annotationTexts),
        )
      }
  }

  private fun annotationComparator(sortOrder: String): Comparator<CaseNoteAnnotationSummary> = if (sortOrder == "asc") {
    compareBy { it.createdDate ?: LocalDateTime.MIN }
  } else {
    compareByDescending { it.createdDate ?: LocalDateTime.MIN }
  }

  private fun highlightAnnotationMatches(originalText: String, annotationTexts: List<String>): String {
    if (annotationTexts.isEmpty()) return originalText

    val matches = annotationTexts
      .mapNotNull { annotationText ->
        val startIndex = originalText.indexOf(annotationText)
        if (startIndex < 0) return@mapNotNull null
        TextMatch(start = startIndex, end = startIndex + annotationText.length, text = annotationText)
      }
      .sortedBy { it.start }

    if (matches.isEmpty()) return originalText

    val nonOverlappingMatches = mutableListOf<TextMatch>()
    var currentEnd = -1

    matches.forEach { match ->
      if (match.start >= currentEnd) {
        nonOverlappingMatches += match
        currentEnd = match.end
      }
    }

    if (nonOverlappingMatches.isEmpty()) return originalText

    val renderedText = StringBuilder()
    var cursor = 0

    nonOverlappingMatches.forEach { match ->
      renderedText.append(originalText.substring(cursor, match.start))
      renderedText.append("<span class=\"annotation-type\">")
      renderedText.append(match.text)
      renderedText.append("</span>")
      cursor = match.end
    }

    renderedText.append(originalText.substring(cursor))
    return renderedText.toString()
  }

  private fun caseNotesComparator(sortField: String, sortOrder: String): Comparator<CaseNoteWithAnnotations> = if (sortOrder == "asc") {
    compareBy { sortDateTime(it, sortField) }
  } else {
    compareByDescending { sortDateTime(it, sortField) }
  }

  private fun normalizeSortField(sortField: String): String = when (sortField.trim().lowercase()) {
    "lastamendeddate" -> LAST_AMENDED_DATE
    else -> CREATED_DATE
  }

  private fun sortDateTime(caseNoteWithAnnotations: CaseNoteWithAnnotations, sortField: String): LocalDateTime {
    val caseNote = caseNoteWithAnnotations.caseNote
    return when (sortField) {
      LAST_AMENDED_DATE -> latestTimelineDate(caseNote.creationDateTime, caseNote.amendments.map { it.creationDateTime })
      else -> caseNote.creationDateTime
    }
  }

  private fun latestTimelineDate(creationDateTime: LocalDateTime, amendmentDateTimes: List<LocalDateTime>): LocalDateTime = amendmentDateTimes
    .maxOrNull()
    ?.takeIf { it.isAfter(creationDateTime) }
    ?: creationDateTime

  private fun persistResponseData(
    responseData: List<JdaDequeueResponseData>,
    requestId: UUID,
    investigationId: UUID,
    prompt: JdaPrompt,
    prisonerNumber: String,
    timeoutReached: () -> Boolean = { false },
  ): Int {
    var processedCount = 0

    responseData.forEachIndexed { itemIndex, caseNoteData ->
      log.info(
        "Persisting analysis snapshot for investigationId={}, caseNoteId={}, requestId={}",
        investigationId,
        caseNoteData.caseNoteId,
        requestId,
      )
      try {
        transactionTemplate.executeWithoutResult {
          persistSnapshot(
            responseData = caseNoteData,
            requestId = requestId,
            investigationId = investigationId,
            prompt = prompt,
            prisonerNumber = prisonerNumber,
          )
        }
      } catch (e: Exception) {
        log.info(
          "Failed to persist analysis snapshot for investigationId={}, caseNoteId={}, requestId={}",
          investigationId,
          caseNoteData.caseNoteId,
          requestId,
        )
        throw e
      }

      log.info(
        "Successfully persisted analysis snapshot for investigationId={}, caseNoteId={}, requestId={}",
        investigationId,
        caseNoteData.caseNoteId,
        requestId,
      )
      processedCount++

      if (itemIndex < responseData.lastIndex && timeoutReached()) {
        return processedCount
      }
    }

    return processedCount
  }

  private fun persistSnapshot(
    responseData: JdaDequeueResponseData,
    requestId: UUID,
    investigationId: UUID,
    prompt: JdaPrompt,
    prisonerNumber: String,
  ) {
    val existingAnalysedCaseNote = caseNoteAnalysedRepository.findByInvestigationIdAndCaseNoteId(
      investigationId = investigationId,
      caseNoteId = responseData.caseNoteId,
    )

    if (existingAnalysedCaseNote != null) {
      caseNoteAnnotationRepository.deleteByCaseNotesAnalysedId(existingAnalysedCaseNote.id)
    }

    val analysedCaseNote = caseNoteAnalysedRepository.saveAndFlush(
      CaseNoteAnalysed(
        id = existingAnalysedCaseNote?.id ?: newUuid(),
        requestId = requestId,
        investigationId = investigationId,
        prisonerNumber = prisonerNumber,
        caseNoteId = responseData.caseNoteId,
        promptKey = prompt.key,
        promptVersion = prompt.version,
        usualBehaviourRelevancy = responseData.usualBehaviourPresentation ?: 0,
        risksAndTriggersRelevancy = responseData.risksAndTriggers ?: 0,
        protectiveFactorsRelevancy = responseData.protectiveFactors ?: 0,
      ),
    )

    responseData.justifyingSpans.forEach { span ->
      insertCaseNoteAnnotation(
        caseNotesAnalysedId = analysedCaseNote.id,
        requestId = requestId,
        investigationId = investigationId,
        caseNoteId = responseData.caseNoteId,
        behaviourType = span.justifies,
        annotatedText = span.text,
        createdDate = LocalDateTime.now(ZoneOffset.UTC),
      )
    }
  }

  private fun insertCaseNoteAnnotation(
    caseNotesAnalysedId: UUID,
    requestId: UUID,
    investigationId: UUID,
    caseNoteId: UUID,
    behaviourType: BehaviourType,
    annotatedText: String,
    createdDate: LocalDateTime,
  ) {
    jdbcTemplate.update(
      """
      INSERT INTO case_note_annotations (
        id,
        case_notes_analysed_id,
        request_id,
        investigation_id,
        case_note_id,
        behaviour_type,
        annotated_text,
        created_date
      ) VALUES (
        :id,
        :caseNotesAnalysedId,
        :requestId,
        :investigationId,
        :caseNoteId,
        :behaviourType,
        :annotatedText,
        :createdDate
      )
      """.trimIndent(),
      MapSqlParameterSource()
        .addValue("id", UUID.randomUUID())
        .addValue("caseNotesAnalysedId", caseNotesAnalysedId)
        .addValue("requestId", requestId)
        .addValue("investigationId", investigationId)
        .addValue("caseNoteId", caseNoteId)
        .addValue("behaviourType", behaviourType.name)
        .addValue("annotatedText", annotatedText)
        .addValue("createdDate", createdDate),
    )
  }

  private data class TextMatch(
    val start: Int,
    val end: Int,
    val text: String,
  )

  private fun behaviourTypeRelevant(analysedCaseNote: CaseNoteAnalysed, behaviourType: BehaviourType): Boolean = analysedCaseNote.relevancyFor(behaviourType) > 1

  private fun Int.toRelevance(): String = when (this) {
    in 3..Int.MAX_VALUE -> "high"
    in 1..2 -> "medium"
    else -> "low"
  }

  private fun timeoutProgressMessage(processedResponseDataCount: Int, totalResponseDataCount: Int): String {
    val processedPercentage = if (totalResponseDataCount == 0) {
      0
    } else {
      (processedResponseDataCount * 100) / totalResponseDataCount
    }

    return "Exited persistAnnotationsFromDequeue early after processing " +
      "$processedResponseDataCount case notes ($processedPercentage%), out of $totalResponseDataCount"
  }

  private fun CaseNoteAnnotation.toSummary() = CaseNoteAnnotationSummary(
    id = id,
    requestId = requestId,
    prisonerNumber = caseNotesAnalysed.prisonerNumber,
    caseNoteId = caseNoteId,
    promptKey = caseNotesAnalysed.promptKey,
    promptVersion = caseNotesAnalysed.promptVersion,
    behaviourType = behaviourType,
    annotatedText = annotatedText,
    createdDate = createdDate,
  )
}
