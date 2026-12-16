package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception

import org.springframework.http.HttpStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaErrorCode

class JdaAsyncFallbackException(
  errorMessage: String?,
  stage: String?,
  httpStatus: HttpStatus,
  cause: Throwable? = null,
  errorCode: String = JdaErrorCode.LLM_REFUSED_REQUEST,
) : JdaException(
  errorCode = errorCode,
  errorMessage = errorMessage,
  stage = stage,
  httpStatus = httpStatus,
  cause = cause,
)
