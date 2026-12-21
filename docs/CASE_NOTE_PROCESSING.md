# Case note processing

## Summary

CSIP Assist helps caseworkers review case notes relevant to an investigation by presenting AI-generated analysis and annotations alongside the original notes. CSIP sends analysis requests to JDA, an API that routes them to an AI agent through the AI Gateway. CSIP stores the analysis, case-note references and annotations—not a copy of the full case note.

When an investigation first needs analysis, CSIP queues the prisoner’s recent case notes through JDA. For later case-note creations or updates, CSIP analyzes only the affected note if the investigation already has analysis; otherwise, it starts the initial flow. JDA usually returns re-analysis results immediately, but a retryable gateway failure sends the request to the queue. A scheduled job collects and stores queued results. When a case note is deleted, CSIP removes its associated analysis and annotations from the relevant investigations.

## Initial Async flow
CSIP Assist is a general term to describe the process of sending case notes to JDA for analysis and presenting the results to users to help them complete the investigation process.

The 'CSIP Assist' process:
- The process is feature-flagged: CSIP Assist must be enabled and current prison must be in scope.
- The API gets the prisoner's case notes (limited to 100 case notes within the past 90 days).
- If no case notes are found, the process ends.
- If there are case notes, the case notes are converted into objects accepted by JDA.
- CSIP sends a `POST` request to JDA's `/v1/queuerequest` endpoint with the objects and the prompt key and prompt version required by the language model.
- The initial CSIP process ends here.

JDA then processes the case notes and returns its analysis:
- JDA processes the case notes using the selected language model prompt.
- JDA stores the completed analysis in its SQS response queue.
- The JDA process ends here.

CSIP has a cron job that periodically processes the JDA response queue:
- A Kubernetes CronJob calls the CSIP API's `POST /queue/case-note-annotations` endpoint at regular intervals.
- The CSIP API retrieves responses from JDA's `GET /v1/dequeueresponse` endpoint and persists the analysis, continuing until the queue is empty or the processing time limit is reached.
- CSIP will persist analysis to its DB tables, specifically case_notes_analysed and case_note_annotations
- The CSIP queue-processing process ends here.

At a later time, a caseworker views one of the CSIP investigation sections:
- Usual behaviour presentation
- Triggers
- Protective factors

These pages render case notes with relevant text highlighted:

- CSIP retrieves persisted annotations for the current investigation.
- CSIP retrieves the source case notes from the Case Notes API.
- CSIP combines the source text with the matching annotations.
- Matching annotation text is wrapped in HTML spans, such as `<span class="annotation-type">`, so CSIP-UI can identify and style it.
- The combined suggestions are returned to CSIP-UI.
- only the annotations that have a relevancy score above 1 are highlighted in the UI. The relevancy score is calculated by JDA and returned with the analysis.

## Synchronous re-analysis flow: case-note creation or update after an investigation has already been triggered

- CSIP identifies the prisoner’s pending investigations.
- If an investigation has no stored analysis, CSIP starts the initial asynchronous analysis flow.
- Otherwise, CSIP fetches the current case note to determine its prison and applies the CSIP Assist feature and prison eligibility checks.
- If the feature is enabled and the prison is eligible, CSIP submits that case note with a `POST` request to JDA's `/v1/submitrequest` endpoint for synchronous re-analysis.
- On success, JDA returns the analysis immediately. CSIP stores it with its case-note references and annotations, creating a record if none exists for that investigation and case note, or replacing the existing analysis and annotations if one does.
- If JDA returns a retryable gateway failure, CSIP submits the same request to `/v1/queuerequest`. JDA processes it asynchronously, and the existing CronJob processes the response queue and persists the analysis.
- If the case note cannot be fetched, no analysis is submitted. Other submission failures, including a failed fallback submission, propagate to the caller.

## Case-note deletions after an investigation has already been triggered

- A case-note deleted domain event is received.
- CSIP identifies the prisoner’s pending investigations.
- For each pending investigation, CSIP removes the stored analysis and evidence spans associated with the deleted case note.
- Analysis for other case notes and investigations remains unchanged.
- No JDA analysis is requested for a deletion.
- The process ends.

## Retry mechanism for JDA calls

The implementation is designed around two separate JDA operations:

### 1. Retrieving a completed analysis from JDA queue

- CSIP sends an HTTP GET request to JDA's `/v1/dequeueresponse` endpoint.
- The HTTP client retries the request automatically when it detects a network exception or an HTTP 5xx response.
- HTTP 4xx responses and successful responses do not use this retry mechanism. JDA's HTTP 404 response is interpreted as an empty queue.
- If all retries fail, the exception is propagated by the queue-processing request, causing the HTTP call to the CSIP queue-processing endpoint to fail.
- The response remains in JDA's queue because it was not acknowledged.

### 2. Acknowledging a retrieved response

- After CSIP successfully persists every case-note item in one complete JDA response, it sends a `POST` request to JDA's `/v1/dequeueresponse` endpoint with the response's receipt ID to acknowledge the whole response. Each item is persisted in its own database transaction, but there is only one acknowledgement for the complete message.
- The acknowledgement call does not use the automatic retry mechanism described above.
- If the acknowledgement call fails, CSIP logs the failure and does not remove or complete the response locally. Persistence and acknowledgement are separate operations, not one transaction, so a failed acknowledgement does not roll back the database work or delete the already-persisted result.
- JDA can therefore return the same complete response, including the same case-note items, again on a later dequeue attempt.
- CSIP reprocesses those items safely: it matches existing analysis to the investigation and case-note identifiers, replaces the existing annotation rows, and does not create duplicate analysis or annotation records.
- Once persisted data is reprocessed, existing analysis and annotation records are replaced rather than duplicated.

### Processed acknowledgement

When a JDA response message has been fully processed and persisted, CSIP sends its receipt ID back to JDA as a processed acknowledgement. JDA can then remove or complete the message as processed. If persistence is incomplete or acknowledgement fails, the message remains available on the JDA response queue for processing again.

### Partial or failed responses

The JDA retry mechanism does not restart or discard database work simply because a response has to be processed again.

- Each case-note item in a JDA response is persisted in its own database transaction.
- If processing reaches the configured duration limit after one or more items have been persisted, those items remain stored and the rest of the response is not acknowledged.
- JDA can return the unacknowledged response later. CSIP starts processing the response again, but finds each existing investigation/case-note analysis and replaces its evidence spans with the latest result.
- Successfully committed items are therefore not duplicated or thrown away. A partially failed item is rolled back by its transaction and may be retried when the response is retrieved again.
- An item that has been fully processed is not persisted a second copy: it is updated or replaced by matching investigation and case-note identifiers.

CSIP does not apply this HTTP retry mechanism to the initial batch submission or the synchronous re-analysis request. Eligible synchronous gateway failures instead fall back to asynchronous submission; other failures propagate to the caller or domain-event handler.

## Retries and acknowledgements

### HMPPS domain events

The HMPPS domain-events queue has its own acknowledgement process, separate from JDA response acknowledgement:

- The SQS listener receives a domain-event notification and passes it to the appropriate handler.
- Spring AWS SQS acknowledges or deletes the message when the listener handler completes without an exception.
- If the handler throws an exception or processing fails, the framework does not acknowledge and delete the message, so it remains available for redelivery.
- A message that repeatedly fails can reach the configured domain-events dead-letter queue.
- A scheduled DLQ retry job periodically moves eligible failed messages back to the main queue for another attempt.

The domain-event acknowledgement therefore depends on successful handler execution. A database or downstream JDA failure that propagates as an exception prevents successful acknowledgement and allows the event to be retried.

### Synchronous re-analysis

The synchronous JDA re-analysis flow does not have an automatic HTTP retry mechanism:

- CSIP sends the case note with a `POST` request to JDA's `/v1/submitrequest` endpoint and waits for JDA's response.
- When a successful HTTP response reports `LLM_REFUSED_REQUEST` at the `GATEWAY` stage with a gateway HTTP status of 401, 403, 429 or 5xx, CSIP submits the same request through `/v1/queuerequest`. The existing queue-processing job later persists and acknowledges the response.
- If the fallback submission fails, that failure propagates.
- If the HTTP call fails because of a network exception or an HTTP 5xx response, the failure propagates instead of being retried automatically by the JDA HTTP client.
- If the synchronous call was triggered by a case-note domain event, failure of the event handler can leave the event available for SQS delivery retry or redelivery through the domain-events dead-letter queue process.
- If JDA responds successfully but persistence fails, the database transaction prevents the partial response from being committed for that case note; the domain-event process can handle redelivery.
- If JDA responds successfully, CSIP stores or replaces the analysis and annotations for the matching investigation and case-note pair, depending on whether a record already exists.

## Application Insights analytics

CSIP sends both custom metrics and custom events to Application Insights. They are used to observe submission volume, processing activity, and case-note deletion outcomes.

### Custom metrics

#### `CaseNotesQueued`

- Recorded when CSIP successfully submits case notes to JDA.
- The metric value is the number of case notes queued or submitted.
- Initial asynchronous analysis records the number of case notes returned for the prisoner.
- Synchronous re-analysis and its asynchronous fallback record a value of `1` for the one case note submitted.

Dimensions:

- `submissionType`: `initial`, `reanalysis` or `reanalysis-fallback`
- `prisonCode`: the prison associated with the submitted case note

#### `InvestigationsProcessed`

- Recorded for each investigation submitted to JDA.
- The metric value is `1`.
- This metric distinguishes initial batch submissions from synchronous re-analysis submissions.

Dimensions:

- `submissionType`: `initial`, `reanalysis` or `reanalysis-fallback`
- `prisonCode`: the prison associated with the submitted case note
- `investigationId`: the CSIP investigation or referral ID used as JDA's correlation ID

### Custom events

The case-note deletion handler emits custom events for its outcome:

- `CaseNoteDeletedFollowingDeletionEvent`: the deleted case note had stored analysis, and the matching analysis and annotations were removed.
- `CaseNoteDeletedNotFound`: no stored analysis was found for the deleted case note and eligible pending investigations.
- `CaseNoteDeletedFailed`: deletion failed and the exception propagated.

Deletion events include dimensions where available, such as `caseNoteId`, `personIdentifier`, and `errorType`.

The Case Notes API client also emits `GetCaseNoteFailed` when a case-note request fails. Its dimensions can include the prisoner or offender identifier, case-note ID, and correlation ID.

These custom metrics and events support operational dashboards and investigations in Application Insights. They complement, rather than replace, application logs and the JDA/CSIP database records.

## 1. Initial analysis flow

The diagrams use Mermaid (install the Mermaid plugin to view them in IntelliJ).

```mermaid
flowchart TD
    A["Initial analysis requested"] --> B{"CSIP Assist enabled<br/>and prison in scope?"}
    B -->|No| C["End process"]
    B -->|Yes| E["Get prisoner's recent case notes"]
    E --> F{"Case notes found?"}
    F -->|No| C
    F -->|Yes| G["Convert notes to JDA objects"]
    G --> H["POST /v1/queuerequest"]
    H -->|Accepted| I["JDA processes request and stores response in its own SQS queue"]
    H -->|Submission fails| AB["Propagate failure"]
    I --> AH["JDA response queue<br/>See CronJob flow"]

    classDef decision fill:#FFFFFF,stroke:#1F2937,stroke-width:2px
    classDef action fill:#DBEAFE,stroke:#3B82F6,stroke-width:2px
    classDef async fill:#FEF3C7,stroke:#F59E0B,stroke-width:2px
    classDef stop fill:#F3F4F6,stroke:#6B7280,stroke-width:2px

    class B,F decision
    class E,G action
    class H,I,AH async
    class C,AB stop
```

## 2. CronJob response-processing flow

This scheduled flow processes responses from both initial asynchronous submissions and synchronous re-analysis fallbacks.

```mermaid
flowchart TD
    AC["Scheduled Kubernetes CronJob"] --> AD["POST CSIP /queue/case-note-annotations"]
    AD --> J["CSIP GET JDA /v1/dequeueresponse"]
    AH["JDA response queue"] -.->|Available for dequeue| J
    J --> K{"Response received?"}
    K -->|No, 404| C["End job"]
    K -->|Dequeue error after retries| AF["Propagate error; job fails"]
    K -->|Yes| L["Persist analysis<br/>(case-note references and annotations)"]
    L -->|Persistence error| AN["Leave response unacknowledged<br/>and propagate error"]
    AN --> AF
    AN -.->|Available for later retry| AH
    L --> M{"All items persisted?"}
    M -->|No, time limit reached| N["Leave response unacknowledged"]
    N --> C
    N -.->|Available for later retry| AH
    M -->|Yes| O["CSIP POST JDA /v1/dequeueresponse<br/>with receipt ID"]
    O --> P{"Acknowledgement succeeds?"}
    P -->|No| AG["Log failure; response remains unacknowledged"]
    AG -.->|Available for later retry| AH
    AG --> AE
    P -->|Yes| Q["JDA removes processed response"]
    Q --> AE{"Processing time<br/>remaining?"}
    AE -->|Yes| J
    AE -->|No| C

    classDef decision fill:#FFFFFF,stroke:#1F2937,stroke-width:2px
    classDef async fill:#FEF3C7,stroke:#F59E0B,stroke-width:2px
    classDef stop fill:#F3F4F6,stroke:#6B7280,stroke-width:2px

    class K,M,P,AE decision
    class AC,AD,AH,J,L,N,O,AG,Q,AN async
    class C,AF stop
```

Items are persisted in separate transactions. If the time limit is reached between items, the job stops without acknowledging the response. A persistence error also leaves it unacknowledged, but propagates and fails the job. Previously committed items remain stored and are safely reprocessed if the response is retrieved again.

## 3. New and updated case-note flow

Each eligible pending investigation is handled separately.

```mermaid
flowchart TD
    A["Case-note created or updated event"] --> B["Find eligible pending investigations"]
    B --> C{"Eligible investigation?"}
    C -->|No| D["End process"]
    C -->|Yes, for each investigation| E{"Investigation has<br/>stored analysis?"}
    E -->|No| F["Fetch case note for prison"]
    F --> G{"Case note found?"}
    G -->|No| D
    G -->|Yes| H["Start initial analysis flow"]
    E -->|Yes| I["Fetch case note"]
    I --> J{"Case note found?"}
    J -->|No| D
    J -->|Yes| K{"Feature and prison eligible?"}
    K -->|No| D
    K -->|Yes| L["POST /v1/submitrequest"]
    L --> M{"Synchronous result?"}
    M -->|Success| N["Store analysis and annotations<br/>(create or replace matching record)"]
    N --> D
    M -->|Retryable gateway failure| O["POST /v1/queuerequest<br/>with same request"]
    O -->|Accepted| P["JDA processes request and stores response in its own SQS queue<br/>See CronJob flow"]
    O -->|Submission fails| Q["Propagate failure"]
    M -->|Other failure| Q

    classDef decision fill:#FFFFFF,stroke:#1F2937,stroke-width:2px
    classDef action fill:#DBEAFE,stroke:#3B82F6,stroke-width:2px
    classDef async fill:#FEF3C7,stroke:#F59E0B,stroke-width:2px
    classDef sync fill:#DCFCE7,stroke:#22C55E,stroke-width:2px
    classDef stop fill:#F3F4F6,stroke:#6B7280,stroke-width:2px

    class C,E,G,J,K,M decision
    class B,F,H,I action
    class O,P async
    class L,N sync
    class D,Q stop
```

## 4. Deleted case-note flow

```mermaid
flowchart TD
    A["Case-note deleted event"] --> B["Find eligible pending investigations"]
    B --> C{"Eligible investigations<br/>with stored analysis for note?"}
    C -->|No| D["End process"]
    C -->|Yes| E["Remove analysis and annotations<br/>for deleted note and investigations"]
    E --> D
    E -->|Deletion fails| F["Propagate failure"]

    classDef decision fill:#FFFFFF,stroke:#1F2937,stroke-width:2px
    classDef action fill:#DBEAFE,stroke:#3B82F6,stroke-width:2px
    classDef stop fill:#F3F4F6,stroke:#6B7280,stroke-width:2px

    class C decision
    class B,E action
    class D,F stop
```
