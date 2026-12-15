package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda

import com.fasterxml.jackson.annotation.JsonInclude

data class JdaRequest<T>(
  val correlationId: String,
  val prompt: JdaPrompt,
  val requestData: T,
  @JsonInclude(JsonInclude.Include.NON_NULL)
  val validityIdentifier: ValidityIdentifier? = null,
)
