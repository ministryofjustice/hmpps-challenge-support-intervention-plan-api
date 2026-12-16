package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.jda

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.reactive.function.client.bodyToMono
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.retryIdempotentRequestOnTransientException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.DownstreamServiceException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaAsyncFallbackException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueAcknowledgementRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaDequeueResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaErrorCode
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaErrorResponse
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaErrorStage
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestResponse

@Component
class JdaClient(
  @Qualifier("jdaWebClient")
  private val webClient: WebClient,
  private val jsonMapper: JsonMapper,
) {

  private companion object {
    private val log: Logger = LoggerFactory.getLogger(this::class.java)
    private const val JDA_FAILED_STATUS = "failed"
    private val GATEWAY_HTTP_STATUS_MARKER = Regex("AI Gateway http error response code:\\s*(\\d{3})\\s*$")
    private val RETRYABLE_GATEWAY_HTTP_STATUSES: Set<Int> = setOf(401, 403, 429) + (500..599).toSet()
  }

  fun <T> submitRequest(
    request: JdaRequest<T>,
  ): JdaRequestResponse = try {
    webClient
      .post()
      .uri("/v1/submitrequest")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(request)
      .exchangeToMono { res ->
        when (res.statusCode()) {
          HttpStatus.OK -> res.bodyToMono<String>().map { it.toSubmitRequestResponse() }
          else -> res.createError()
        }
      }
      .block()
      ?: throw DownstreamServiceException("Submit request returned null response", RuntimeException("No response body"))
  } catch (e: WebClientResponseException) {
    throw e.toJdaException()
  } catch (e: JdaException) {
    throw e
  } catch (e: DownstreamServiceException) {
    throw e
  } catch (e: Exception) {
    throw DownstreamServiceException("Submit case notes request failed", e)
  }

  private fun String.toSubmitRequestResponse(): JdaRequestResponse {
    val root = jsonMapper.readTree(this)
    if (root.get("status")?.asString() == JDA_FAILED_STATUS) {
      throw root.get("responseData").toGatewayFailureException()
    }
    return jsonMapper.treeToValue(root, JdaRequestResponse::class.java)
  }

  private fun JsonNode?.toGatewayFailureException(): JdaException {
    val code = this?.get("code")?.asString()
    val message = this?.get("message")?.asString()
    val stage = this?.get("stage")?.asString()
    val gatewayHttpStatus = extractGatewayHttpStatus(message)

    val isRetryableGatewayFailure = code == JdaErrorCode.LLM_REFUSED_REQUEST &&
      stage == JdaErrorStage.GATEWAY &&
      gatewayHttpStatus != null &&
      gatewayHttpStatus in RETRYABLE_GATEWAY_HTTP_STATUSES

    log.warn(
      "JDA synchronous submitRequest returned status=failed, code={}, stage={}, gatewayHttpStatus={}, fallbackEligible={}",
      code,
      stage,
      gatewayHttpStatus,
      isRetryableGatewayFailure,
    )

    return if (isRetryableGatewayFailure) {
      JdaAsyncFallbackException(message, stage, HttpStatus.OK)
    } else {
      JdaException(code, message, stage, HttpStatus.OK)
    }
  }

  private fun extractGatewayHttpStatus(message: String?): Int? = message?.let {
    GATEWAY_HTTP_STATUS_MARKER.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull()
  }

  private fun WebClientResponseException.toJdaException(): JdaException {
    val httpStatus = HttpStatus.resolve(statusCode.value()) ?: HttpStatus.INTERNAL_SERVER_ERROR
    val errorResponse = try {
      getResponseBodyAs(JdaErrorResponse::class.java)
    } catch (parseException: Exception) {
      log.warn("Failed to parse JDA error response body for httpStatus={}", httpStatus, parseException)
      null
    }

    val errorCode = errorResponse?.error?.code
    val errorMessage = errorResponse?.error?.message ?: message
    val stage = errorResponse?.error?.stage

    return JdaException(errorCode, errorMessage, stage, httpStatus, this)
  }

  fun <T> queueRequest(
    request: JdaRequest<T>,
  ) {
    try {
      webClient
        .post()
        .uri("/v1/queuerequest")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchangeToMono { res ->
          when (res.statusCode()) {
            HttpStatus.ACCEPTED -> Mono.empty()
            else -> res.createError()
          }
        }
        .block()
    } catch (e: Exception) {
      throw DownstreamServiceException("Queue JDA request failed", e)
    }
  }

  fun getCaseNoteAnnotationsFromQueue(): JdaDequeueResponse? = try {
    webClient
      .get()
      .uri("/v1/dequeueresponse")
      .accept(MediaType.APPLICATION_JSON)
      .exchangeToMono { res ->
        when (res.statusCode()) {
          HttpStatus.OK -> res.bodyToMono<JdaDequeueResponse>()
          HttpStatus.NOT_FOUND -> Mono.empty()
          else -> res.createError()
        }
      }
      .retryIdempotentRequestOnTransientException()
      .block()
  } catch (e: Exception) {
    throw DownstreamServiceException("Get case note annotations from queue failed", e)
  }

  fun acknowledgeCaseNoteAnnotationsMessage(receiptId: String) {
    try {
      webClient
        .post()
        .uri("/v1/dequeueresponse")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(JdaDequeueAcknowledgementRequest(receiptId = receiptId))
        .exchangeToMono { res ->
          when (res.statusCode()) {
            HttpStatus.OK -> Mono.empty()
            else -> res.createError()
          }
        }
        .block()
    } catch (e: Exception) {
      throw DownstreamServiceException("Failed to acknowledge case note annotations message with receiptId=$receiptId", e)
    }
  }
}
