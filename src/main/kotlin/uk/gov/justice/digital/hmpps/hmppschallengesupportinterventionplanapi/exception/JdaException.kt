package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception

import org.springframework.http.HttpStatus

open class JdaException(
  val errorCode: String?,
  val errorMessage: String?,
  val stage: String?,
  val httpStatus: HttpStatus,
  cause: Throwable? = null,
) : RuntimeException(
  "JDA request failed with httpStatus=${httpStatus.value()}, errorCode=$errorCode, stage=$stage, message=$errorMessage",
  cause,
)
