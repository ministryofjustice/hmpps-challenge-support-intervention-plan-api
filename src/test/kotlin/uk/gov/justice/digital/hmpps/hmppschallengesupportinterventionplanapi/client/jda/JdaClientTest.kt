package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.client.jda

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.exactly
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import tools.jackson.module.kotlin.jsonMapper
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.BehaviourType
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.enumeration.JdaDequeueResponseStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.DownstreamServiceException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaAsyncFallbackException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.exception.JdaException
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.integration.wiremock.JdaMockServer
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaPrompt
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequest
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JdaRequestStatus
import uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.model.jda.JustifyingSpan
import java.time.LocalDateTime
import java.util.UUID

class JdaClientTest {
  private lateinit var client: JdaClient

  @BeforeEach
  fun resetMocks() {
    server.resetRequests()
    val webClient = WebClient.create("http://localhost:${server.port()}")
    client = JdaClient(webClient, jsonMapper())
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue - success`() {
    server.stubDequeueResponse()

    val result = client.getCaseNoteAnnotationsFromQueue()

    assertThat(result).isNotNull
    assertThat(result?.requestId).isEqualTo(UUID.fromString("f091bc73-4f88-4ff6-9e50-5148d29ed3f6"))
    assertThat(result?.correlationId).isEqualTo(UUID.fromString("f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"))
    assertThat(result?.prompt?.key).isEqualTo("case-note-analysis")
    assertThat(result?.prompt?.version).isEqualTo(3)
    assertThat(result?.status).isEqualTo(JdaDequeueResponseStatus.SUCCEEDED)
    assertThat(result?.responseData).hasSize(1)
    assertThat(result?.responseData?.first()?.caseNoteId).isEqualTo(UUID.fromString("11111111-1111-1111-1111-111111111111"))
    assertThat(result?.responseData?.first()?.justifyingSpans).containsExactly(
      JustifyingSpan(
        text = "annotated text",
        justifies = BehaviourType.PROTECTIVE_FACTORS,
      ),
    )
    assertThat(result?.metaData?.completedAt).isEqualTo(LocalDateTime.parse("2026-06-27T09:55:03"))
    assertThat(result?.metaData?.completionMs).isEqualTo(1200)

    server.verify(exactly(1), getRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue - not found returns null`() {
    server.stubDequeueResponseNotFound()

    val result = client.getCaseNoteAnnotationsFromQueue()

    assertThat(result).isNull()
    server.verify(exactly(1), getRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue - accepts case_note_id`() {
    server.stubFor(
      get("/v1/dequeueresponse")
        .willReturn(
          aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody(
              """
              {
                "requestId": "01a067ab-ab44-77b8-b127-423c9a0d52d6",
                "correlationId": "019fcc4c-fff1-71ce-b853-b52f0b52cc72",
                "receiptId": "receipt-case-note-id-test",
                "prompt": {
                  "key": "case-note-analysis",
                  "version": 1
                },
                "status": "succeeded",
                "responseData": [
                  {
                    "case_note_id": "76304207-b018-4812-a3bf-f294a05347e8",
                    "justifying_spans": [
                      {
                        "text": "he appeared visibly anxious and withdrawn upon arrival",
                        "justifies": "usual_behaviour_presentation"
                      }
                    ],
                    "usual_behaviour_presentation": 3,
                    "risks_and_triggers": 2,
                    "protective_factors": 4,
                    "comment": "Anxious/withdrawn on arrival"
                  }
                ],
                "metaData": {
                  "requestType": "async",
                  "submittedAt": "2026-09-03T14:28:18Z",
                  "processedAt": "2026-09-03T14:28:18Z",
                  "receivedAt": "2026-09-03T14:28:18Z",
                  "completedAt": "2026-09-03T14:28:44Z",
                  "completionMs": 25198
                }
              }
              """.trimIndent(),
            )
            .withStatus(200),
        ),
    )

    val result = client.getCaseNoteAnnotationsFromQueue()

    assertThat(result).isNotNull
    assertThat(result?.responseData).hasSize(1)
    assertThat(result?.responseData?.first()?.caseNoteId).isEqualTo(UUID.fromString("76304207-b018-4812-a3bf-f294a05347e8"))
    server.verify(exactly(1), getRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `getCaseNoteAnnotationsFromQueue - downstream service exception`() {
    server.stubDequeueResponseException()

    val exception = assertThrows<DownstreamServiceException> { client.getCaseNoteAnnotationsFromQueue() }

    assertThat(exception.message).isEqualTo("Get case note annotations from queue failed")
    assertThat(exception.cause).isInstanceOf(WebClientResponseException::class.java)
    server.verify(exactly(4), getRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `submitRequest - success returns response with annotations`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequest()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val result = client.submitRequest(request)

    assertThat(result.requestId).isNotNull()
    assertThat(result.correlationId.toString()).isEqualTo(correlationId)
    assertThat(result.prompt.key).isEqualTo("case-note-analysis")
    assertThat(result.status).isEqualTo(JdaRequestStatus.SUCCEEDED)
    assertThat(result.responseData).hasSize(1)

    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/submitrequest")))
  }

  @Test
  fun `submitRequest - posts exactly once on success`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequest()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = listOf("case note"),
    )

    client.submitRequest(request)

    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/submitrequest")))
  }

  @Test
  fun `submitRequest - JDA error without parseable body throws JdaException`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestException()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
    assertThat(exception.errorCode).isNull()
    assertThat(exception.httpStatus).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
    assertThat(exception.cause).isInstanceOf(WebClientResponseException::class.java)
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/submitrequest")))
  }

  @Test
  fun `submitRequest - other JDA error codes throw generic JdaException`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestOtherError()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
    assertThat(exception.errorCode).isEqualTo("VALIDATION_ERROR")
    assertThat(exception.errorMessage).isEqualTo("The request payload was invalid")
    assertThat(exception.stage).isEqualTo("validation")
    assertThat(exception.httpStatus).isEqualTo(HttpStatus.BAD_REQUEST)
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/submitrequest")))
  }

  @ParameterizedTest
  @ValueSource(ints = [401, 403, 429, 500, 502, 503, 504])
  fun `submitRequest - HTTP 200 failed LLM_REFUSED_REQUEST GATEWAY with retryable gateway status throws JdaAsyncFallbackException`(gatewayStatus: Int) {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      message = "AI Gateway api call exception:com.openai.errors.UnauthorizedException: $gatewayStatus: some message, AI Gateway http error response code: $gatewayStatus",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaAsyncFallbackException> { client.submitRequest(request) }

    assertThat(exception.errorCode).isEqualTo("LLM_REFUSED_REQUEST")
    assertThat(exception.stage).isEqualTo("GATEWAY")
    assertThat(exception.httpStatus).isEqualTo(HttpStatus.OK)
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/submitrequest")))
  }

  @ParameterizedTest
  @ValueSource(ints = [400, 404, 422])
  fun `submitRequest - HTTP 200 failed with non-retryable gateway status does not trigger fallback`(gatewayStatus: Int) {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      message = "AI Gateway api call exception: some message, AI Gateway http error response code: $gatewayStatus",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
    assertThat(exception.errorCode).isEqualTo("LLM_REFUSED_REQUEST")
  }

  @Test
  fun `submitRequest - HTTP 200 failed with incorrect error code does not trigger fallback`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      code = "RESPONSE_CONTRACT_VALIDATION_FAILED",
      message = "AI Gateway http error response code: 503",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
    assertThat(exception.errorCode).isEqualTo("RESPONSE_CONTRACT_VALIDATION_FAILED")
  }

  @Test
  fun `submitRequest - HTTP 200 failed with incorrect stage does not trigger fallback`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      stage = "REQUEST_CONTRACT_VALIDATION_FAILED",
      message = "AI Gateway http error response code: 503",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
    assertThat(exception.stage).isEqualTo("REQUEST_CONTRACT_VALIDATION_FAILED")
  }

  @Test
  fun `submitRequest - HTTP 200 failed with missing gateway http status marker does not trigger fallback`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      message = "AI Gateway api call exception:com.openai.errors.UnauthorizedException: 401: Authentication Error",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
  }

  @Test
  fun `submitRequest - HTTP 200 failed with malformed gateway http status marker does not trigger fallback`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubSubmitRequestFailed(
      message = "AI Gateway http error response code: not-a-number",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
  }

  @Test
  fun `submitRequest - HTTP 200 failed with an earlier marker occurrence uses the final gateway http status`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    // An earlier, non-retryable status (400) appears first in the message (e.g. from a nested/retried error),
    // but the final marker occurrence at the end of the message (503) must be the one that is used.
    server.stubSubmitRequestFailed(
      message = "First attempt: AI Gateway http error response code: 400, retried and failed again: " +
        "AI Gateway http error response code: 503",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaAsyncFallbackException> { client.submitRequest(request) }

    assertThat(exception.errorCode).isEqualTo("LLM_REFUSED_REQUEST")
    assertThat(exception.stage).isEqualTo("GATEWAY")
    assertThat(exception.httpStatus).isEqualTo(HttpStatus.OK)
  }

  @Test
  fun `submitRequest - HTTP 200 failed with unrelated numbers in message does not falsely extract gateway status`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    // The message contains a "503" that is NOT the gateway http status marker - it must be ignored.
    server.stubSubmitRequestFailed(
      message = "Retried 503 times before giving up, no explicit marker present",
    )

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<JdaException> { client.submitRequest(request) }

    assertThat(exception).isNotInstanceOf(JdaAsyncFallbackException::class.java)
  }

  @Test
  fun `queueRequest - successful accepted response`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubQueueRequestAccepted()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = listOf("case note"),
    )

    client.queueRequest(request)

    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/queuerequest")))
  }

  @Test
  fun `queueRequest - downstream failure`() {
    val correlationId = "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb"
    server.stubQueueRequestException()

    val request = JdaRequest(
      correlationId = correlationId,
      prompt = JdaPrompt(key = "case-note-analysis", version = 0),
      requestData = emptyList<String>(),
    )

    val exception = assertThrows<DownstreamServiceException> { client.queueRequest(request) }

    assertThat(exception.message).isEqualTo("Queue JDA request failed")
    assertThat(exception.cause).isInstanceOf(WebClientResponseException::class.java)
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/queuerequest")))
  }

  @Test
  fun `acknowledgeCaseNoteAnnotationsMessage - successful acknowledgement`() {
    val receiptId = "receipt-123-abc"
    server.stubAcknowledgeDequeueResponseSuccess()

    client.acknowledgeCaseNoteAnnotationsMessage(receiptId)

    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `acknowledgeCaseNoteAnnotationsMessage - server error throws exception`() {
    val receiptId = "receipt-456-def"
    server.stubAcknowledgeDequeueResponseException()

    val exception = assertThrows<DownstreamServiceException> {
      client.acknowledgeCaseNoteAnnotationsMessage(receiptId)
    }

    assertThat(exception.message).containsIgnoringCase("acknowledge")
    assertThat(exception.message).containsIgnoringCase(receiptId)
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  @Test
  fun `acknowledgeCaseNoteAnnotationsMessage - unauthorized error throws exception`() {
    val receiptId = "receipt-789-ghi"
    server.stubAcknowledgeDequeueResponseUnauthorized()

    val exception = assertThrows<DownstreamServiceException> {
      client.acknowledgeCaseNoteAnnotationsMessage(receiptId)
    }

    assertThat(exception.message).containsIgnoringCase("acknowledge")
    server.verify(exactly(1), postRequestedFor(urlEqualTo("/v1/dequeueresponse")))
  }

  companion object {
    @JvmField
    internal val server = JdaMockServer()

    @BeforeAll
    @JvmStatic
    fun startMocks() {
      server.start()
    }

    @AfterAll
    @JvmStatic
    fun stopMocks() {
      server.stop()
    }
  }
}
