package uk.gov.justice.digital.hmpps.hmppschallengesupportinterventionplanapi.integration.wiremock

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import com.github.tomakehurst.wiremock.stubbing.StubMapping
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext

class JdaMockServer : WireMockServer(8114) {
  private companion object {
    const val DEQUEUE_SCENARIO = "jda-dequeue"
    const val AFTER_FIRST_DEQUEUE = "after-first-dequeue"
  }

  fun stubDequeueResponse(): StubMapping = stubFor(
    get("/v1/dequeueresponse")
      .willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(
            """
            {
              "requestId": "f091bc73-4f88-4ff6-9e50-5148d29ed3f6",
              "correlationId": "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb",
              "receiptId": "receipt-jda-12345",
              "prompt": {
                "key": "case-note-analysis",
                "version": 3
              },
              "status": "succeeded",
              "responseData": [
                {
                  "case_note_id": "11111111-1111-1111-1111-111111111111",
                  "justifying_spans": [
                    {
                      "text": "annotated text",
                      "justifies": "protective_factors"
                    }
                  ]
                }
              ],
              "metaData": {
                "requestType": "async",
                "completedAt": "2026-06-27T09:55:03Z",
                "completionMs": 1200
              }
            }
            """.trimIndent(),
          )
          .withStatus(200),
      ),
  )

  fun stubDequeueResponseThenNotFound(responseBody: String = defaultDequeueResponseBody()) {
    stubFor(
      get("/v1/dequeueresponse")
        .inScenario(DEQUEUE_SCENARIO)
        .whenScenarioStateIs(STARTED)
        .willSetStateTo(AFTER_FIRST_DEQUEUE)
        .willReturn(
          aResponse().withHeader("Content-Type", "application/json").withBody(responseBody).withStatus(200),
        ),
    )

    stubFor(
      get("/v1/dequeueresponse")
        .inScenario(DEQUEUE_SCENARIO)
        .whenScenarioStateIs(AFTER_FIRST_DEQUEUE)
        .willReturn(aResponse().withStatus(404)),
    )
  }

  private fun defaultDequeueResponseBody() =
    """
        {
          "requestId": "f091bc73-4f88-4ff6-9e50-5148d29ed3f6",
          "correlationId": "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb",
          "prompt": {
            "key": "case-note-analysis",
            "version": 3
          },
          "status": "succeeded",
          "responseData": [
            {
              "case_note_id": "11111111-1111-1111-1111-111111111111",
              "justifying_spans": [
                {
                  "text": "annotated text",
                  "justifies": "protective_factors"
                }
              ]
            }
          ],
          "metaData": {
            "requestType": "async",
            "completedAt": "2026-06-27T09:55:03Z",
            "completionMs": 1200
          }
        }
    """.trimIndent()

  fun stubDequeueResponseNotFound(): StubMapping = stubFor(
    get("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(404)),
  )

  fun stubDequeueResponseUnauthorized(): StubMapping = stubFor(
    get("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(401)),
  )

  fun stubDequeueResponseException(): StubMapping = stubFor(
    get("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(500)),
  )

  fun stubSubmitRequest(): StubMapping = stubFor(
    post("/v1/submitrequest")
      .willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(
            """
            {
              "requestId": "f091bc73-4f88-4ff6-9e50-5148d29ed3f6",
              "correlationId": "f4f7ac6f-1d75-472f-a3a0-f0ee8a33fbbb",
              "receiptId": "receipt-jda-12345",
              "prompt": {
                "key": "case-note-analysis",
                "version": 0
              },
              "status": "succeeded",
              "responseData": [
                {
                  "case_note_id": "11111111-1111-1111-1111-111111111111",
                  "justifying_spans": [
                    {
                      "text": "annotated text",
                      "justifies": "protective_factors"
                    }
                  ]
                }
              ],
              "metaData": {
                "requestType": "async",
                "submittedAt": "2026-06-27T09:55:03Z"
              }
            }
            """.trimIndent(),
          )
          .withStatus(200),
      ),
  )

  fun stubSubmitRequestException(): StubMapping = stubFor(
    post("/v1/submitrequest")
      .willReturn(aResponse().withStatus(500)),
  )

  fun stubSubmitRequestFailed(
    code: String = "LLM_REFUSED_REQUEST",
    stage: String = "GATEWAY",
    message: String = "AI Gateway api call exception:com.openai.errors.UnauthorizedException: 401: Authentication Error, Invalid API key provided..message, AI Gateway http error response code: 401",
  ): StubMapping = stubFor(
    post("/v1/submitrequest")
      .willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(
            """
            {
              "requestId": "01a27e8f-3f98-714d-ba42-380546070bdc",
              "correlationId": "240282c0-864c-4c12-b903-c07571c6eec1",
              "prompt": {
                "key": "5ccc5bbc-a875-4f07-8379-2d2980ced2ee",
                "version": 1
              },
              "status": "failed",
              "receiptId": null,
              "responseData": {
                "code": "$code",
                "message": "$message",
                "stage": "$stage"
              },
              "missingIdentifiers": [],
              "metaData": {
                "requestType": "sync",
                "submittedAt": "2026-06-27T09:55:03Z"
              }
            }
            """.trimIndent(),
          )
          .withStatus(200),
      ),
  )

  fun stubSubmitRequestOtherError(): StubMapping = stubFor(
    post("/v1/submitrequest")
      .willReturn(
        aResponse()
          .withHeader("Content-Type", "application/json")
          .withBody(
            """
            {
              "error": {
                "code": "VALIDATION_ERROR",
                "message": "The request payload was invalid",
                "stage": "validation"
              }
            }
            """.trimIndent(),
          )
          .withStatus(400),
      ),
  )

  fun stubQueueRequestAccepted(): StubMapping = stubFor(
    post("/v1/queuerequest")
      .willReturn(aResponse().withStatus(202)),
  )

  fun stubQueueRequestException(): StubMapping = stubFor(
    post("/v1/queuerequest")
      .willReturn(aResponse().withStatus(500)),
  )

  fun stubAcknowledgeDequeueResponseSuccess(): StubMapping = stubFor(
    post("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(200)),
  )

  fun stubAcknowledgeDequeueResponseException(): StubMapping = stubFor(
    post("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(500)),
  )

  fun stubAcknowledgeDequeueResponseUnauthorized(): StubMapping = stubFor(
    post("/v1/dequeueresponse")
      .willReturn(aResponse().withStatus(401)),
  )
}

class JdaSearchExtension :
  BeforeAllCallback,
  AfterAllCallback,
  BeforeEachCallback {
  companion object {
    @JvmField
    val jda = JdaMockServer()
  }

  override fun beforeAll(context: ExtensionContext) {
    jda.start()
  }

  override fun beforeEach(context: ExtensionContext) {
    jda.resetRequests()
  }

  override fun afterAll(context: ExtensionContext) {
    jda.stop()
  }
}
