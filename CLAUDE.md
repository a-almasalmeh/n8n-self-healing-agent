# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

Bachelor's thesis prototype: an n8n "self-healing agent". When an n8n workflow fails, an n8n Error Workflow POSTs the error plus the full workflow JSON to a Spring Boot backend. The backend asks Claude for a diagnosis and 1–3 repair proposals. In a React dashboard (human-in-the-loop), a human picks a proposal and either fixes the error themselves using its step-by-step guide or approves its automatic repair. They can also reject all proposals. Nothing is written to n8n without a human decision: the backend writes the repaired workflow back to n8n through the n8n public API only when someone approves a proposal that has an automatic repair.

Code identifiers are English, but the LLM prompt, log output, README and commit context are partly German. Keep the prompt in German unless asked otherwise. `latex/` (untracked) holds thesis chapter drafts, not code.

## Commands

Backend (Java 17, Spring Boot 4, Maven wrapper). **Run from the repo root**, because the API key file is imported through a relative path:

```bash
./mvnw spring-boot:run                 # start backend on :8080
./mvnw test                            # run tests
./mvnw test -Dtest=N8nHealingAgentApplicationTests#contextLoads   # single test
./mvnw package                         # build jar into target/
```

Secrets live in `src/main/resources/application-local.properties` (gitignored): `anthropic.api.key=sk-ant-...`, `n8n.api.url=http://localhost:5678/api/v1` and `n8n.api.key=...` (created in n8n under Settings → n8n API). `application.properties` loads the file with `spring.config.import=optional:file:...`. If a key is missing, `LlmService` or `N8nApiService` cannot resolve its `${...}` placeholder, so both startup and the `@SpringBootTest` context test fail.

Frontend (`frontend/`, React 19 + Vite + Tailwind 4 + TypeScript):

```bash
cd frontend
npm install
npm run dev      # dashboard on :5173
npm run build    # tsc -b && vite build
npm run lint     # oxlint
```

n8n locally: `docker compose up -d` (container `n8n-prototype`, port 5678). From inside Docker, n8n reaches the backend at `host.docker.internal:8080`.

To test the analysis without n8n, POST a payload to `http://localhost:8080/api/webhook/error`. The README (section "Schritt 6") has a ready-made `curl` example. Approving such an incident fails with 502, because its `workflow_id` does not exist in n8n. Resolve-manually and reject still work. Testing write-back needs a real failing workflow in n8n.

## Architecture

Request flow: `WebhookController` (`/api/webhook`) → `LlmService` → Anthropic API → `HealingIncident` stored in memory → dashboard polls it. On approve: `WebhookController` → `N8nApiService` → n8n public API.

- **`WebhookController`**: holds all REST endpoints.
  - Endpoints: `POST /error`, `GET /incidents`, `POST /incidents/{id}/approve`, `POST /incidents/{id}/resolve-manually` and `POST /incidents/{id}/reject`. `approve` and `resolve-manually` take `{"proposal_id": ...}`; `reject` has no body.
  - All three decisions go through `decide()`. It returns 404 for an unknown incident and 400 for an unknown proposal or for `approve` on a proposal without an automatic repair. It returns 409 if the incident is no longer `PENDING`.
  - Incidents are held in a `CopyOnWriteArrayList` field on the controller. There is no database, so everything is lost on restart.
  - `POST /error` is synchronous and blocks until Claude responds. It answers `{incident_id, status}`, which n8n ignores.
  - CORS is open (`*`).
- **Study instrumentation (`StudyLogService`)**: `/error` records the arrival time and the LLM call duration on the incident. Every decision (`APPROVED`, `RESOLVED_MANUALLY`, `REJECTED`) appends a line to `studien_ergebnisse.csv`. The path is resolved relative to the working directory. The columns are `id;failed_node;status;llm_duration_ms;total_duration_ms;cause_location;proposal_count;chosen_position;chosen_llm_rank;repair_mode`. `FAILED` incidents are never decided, so they are not logged. These numbers feed the thesis evaluation, so keep the CSV format stable. The CSV is untracked and may hold test data, so do not commit it.
- **`LlmService`**: calls the Anthropic Java SDK (`anthropic-java`) with a German system prompt and a user message. The message holds the failed node, the error message and the full workflow JSON, wrapped in XML tags and marked as data, not instructions.
  - Settings are hard-coded: `Model.CLAUDE_OPUS_5_5`, `maxTokens(16000)`, effort `HIGH`, and Structured Outputs with `RESPONSE_SCHEMA`.
  - Claude returns `diagnosis`, `cause_location` (`WORKFLOW` or `EXTERNAL`) and 1–3 `proposals`. Each proposal has `title`, `description`, `steps` and `changed_nodes`. Changed nodes are complete nodes encoded as JSON strings, because node parameters have no fixed schema.
  - For each proposal, `applyChangedNodes` merges the changed nodes into a deep copy of the original workflow, which becomes its `repaired_workflow_json`.
  - The proposal keeps only its steps and gets no automatic repair if a changed node is unknown, duplicated, changes its type, is invalid JSON or changes nothing. With `EXTERNAL`, changed nodes are ignored.
  - Proposals are shuffled and numbered by `position`, so their place in the dashboard does not bias the choice. Claude's original order stays in `llmRank`. It has no getter, so only the study log sees it.
  - `analyzeError` never throws. On `max_tokens`, a refusal, empty output or any exception, it returns `RepairAnalysis.failed(...)`, and the incident gets status `FAILED`.
- **Write-back (`N8nApiService`)**: `approve` first GETs the current workflow and compares its `versionId` with the one in `original_workflow_json`. If they differ, it returns 409 and writes nothing, so changes made in n8n since the error are not overwritten. The check is skipped when the payload has no `versionId`, as in the curl test. Otherwise it PUTs `/api/v1/workflows/{id}` with only `name`, `nodes`, `connections`, `settings` and `staticData`, because n8n rejects read-only and unknown fields. n8n republishes an active workflow automatically. If n8n returns an error or cannot be reached, the endpoint answers 502 and the incident stays `PENDING`, so the user can retry.
  - `decide()` holds `synchronized (incident)` for the whole write-back. This is the same monitor as `HealingIncident.resolve`, so a concurrent second decision waits and then gets 409.
  - `resolvedTime` is set after a successful write-back, so `total_duration_ms` includes it.
  - The `RestClient` uses HTTP/1.1 with timeouts (5 s connect, 30 s read). Java's default `HttpClient` sends an h2c upgrade request, which n8n never answers, so without this the approve request hung forever.
- **Repair invariants**: The prompt allows Claude to change only existing nodes. It may not add nodes or touch `connections`, it never changes credentials in the workflow, and it keeps data types. Each proposal's automatic repair must do exactly what its steps describe. `mergeNode` enforces part of this in code:
  - `id`, `name`, `type`, `typeVersion`, `position`, `credentials` and `webhookId` always come from the original.
  - Keys Claude left out are taken from the original.
  - Key order follows the original, so the dashboard diff shows only real changes.
- **Models**: snake_case field names are used on purpose, because the models are serialized straight to and from JSON.
  - `N8nWebhookPayload`: the incoming error.
  - `HealingIncident`: payload, `diagnosis`, `cause_location`, `proposals`, status, `selected_proposal_id`, `repair_mode` and timing fields. Status is `PENDING|APPROVED|RESOLVED_MANUALLY|REJECTED|FAILED`; `repair_mode` is `AUTOMATIC|MANUAL`. `resolve()` is `synchronized` and only succeeds while the incident is `PENDING`.
  - `RepairProposal`: `title`, `description`, `steps`, `repaired_workflow_json` (or `null`), `changed_node_names` and `position`.
  - `RepairAnalysis`: the LLM result.
  - Jackson 3 is used (`tools.jackson.*` packages, not `com.fasterxml`).
- **Frontend**:
  - `App.tsx` has a hard-coded `API_BASE = 'http://localhost:8080/api/webhook'` and polls `/incidents` every 5 s. It provides the list filters (Alle / Pending / Bearbeitet) and "Alle verwerfen" (`reject`).
  - `ProposalSection.tsx` shows the diagnosis and the proposals. For the selected proposal the user picks one of two tabs:
    - "Selbst reparieren": the steps plus the button "Erledigt, selbst behoben" (`resolve-manually`).
    - "Automatisch reparieren": the diff plus the button "Reparatur freigeben" (`approve`). This tab is disabled when the proposal has no automatic repair.
  - `types.ts` mirrors the backend JSON.
  - `DiffView.tsx` and `jsonDiff.ts` render a side-by-side, line-based diff (npm `diff`) of the original versus the selected proposal's repaired workflow, with unchanged context collapsed.
