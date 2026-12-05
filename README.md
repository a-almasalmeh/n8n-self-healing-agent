# n8n Self-Healing Agent

**KI-gestützte, automatisierte Fehlerbehebung von n8n-Workflows mit Human-in-the-Loop-Freigabe**


---

## Motivation

Low-Code-/No-Code-Plattformen wie [n8n](https://n8n.io) ermöglichen es auch Nutzern ohne tiefe Programmierkenntnisse, Geschäftsprozesse zu automatisieren. Die so entstehenden Workflows sind jedoch fehleranfällig: Ändert sich ein Datenformat, fällt eine API aus oder werden Zugriffslimits überschritten, bricht der Workflow ab – und ein Entwickler muss den Fehler manuell beheben.

Dieses Projekt untersucht, wie ein **Large Language Model (LLM)** – aktuell **Claude Opus 5.5** von Anthropic – fehlgeschlagene Workflows analysieren und Lösungsvorschläge erzeugen kann. Da KI-basierte Änderungen selbst fehleranfällig sind, werden sie **nicht ohne Zustimmung angewendet**: Ein Mensch wählt in einem Review-Dashboard einen Vorschlag aus. Er behebt den Fehler dann entweder selbst anhand der Anleitung oder gibt die automatische Reparatur frei. Er kann auch alle Vorschläge verwerfen. Erst nach der Freigabe schreibt das Backend den reparierten Workflow über die n8n-API zurück nach n8n.

---

## Inhaltsverzeichnis

1. [Systemarchitektur & Ablauf](#1-systemarchitektur--ablauf)
2. [Tech-Stack](#2-tech-stack)
3. [Voraussetzungen & Installation](#3-voraussetzungen--installation)
4. [API-Endpunkte im Überblick](#4-api-endpunkte-im-überblick)
5. [Projektstruktur](#5-projektstruktur)
6. [Aktueller Stand & Einschränkungen](#6-aktueller-stand--einschränkungen)

---

## 1. Systemarchitektur & Ablauf

```
┌──────────────────────┐      HTTP POST       ┌────────────────────────────┐
│        n8n           │  /api/webhook/error  │    Spring Boot Backend     │
│                      │ ───────────────────▶ │        (Port 8080)         │
│  Workflow schlägt    │                      │                            │
│  fehl → Error Trigger│                      │  WebhookController         │
│  → HTTP Request      │  GET/PUT  /api/v1/   │        │                   │
│  (→ Telegram, opt.)  │ ◀─────────────────── │        │   N8nApiService   │
└──────────────────────┘    workflows/{id}    │        ▼   (bei Freigabe)  │
                                              │  LlmService ───────────────┼──┐
                                              │        │                   │  │ Messages API (HTTPS)
                                              │        ▼                   │  │
                                              │  HealingIncident (PENDING) │  ▼
                                              │  In-Memory-Speicher        │ ┌───────────────────┐
                                              └────────────▲───────────────┘ │  Anthropic API    │
                                                           │                 │  Claude Opus 5.5  │
                                   GET /incidents          │                 │  (Cloud)          │
                                   POST …/approve          │                 └───────────────────┘
                                   POST …/resolve-manually │
                                   POST …/reject           │
                                              ┌────────────┴───────────────┐
                                              │   React Review-Dashboard   │
                                              │   (Vite, Port 5173)        │
                                              │   Human-in-the-Loop        │
                                              └────────────────────────────┘
```

### Ablauf im Detail

1. **Fehler in n8n (Error Trigger)**
   Ein überwachter n8n-Workflow bricht zur Laufzeit ab. In seinen Workflow-Einstellungen ist ein separater *Error Workflow* hinterlegt, der mit einem **Error Trigger**-Node startet. Dieser Error Workflow sammelt die Fehlerinformationen (ID des Workflows, fehlgeschlagener Node, Fehlermeldung) sowie das vollständige Workflow-JSON (z. B. über den n8n-Node bzw. die n8n-API „Get Workflow“) und sendet sie per **HTTP Request**-Node an das Backend.

2. **Spring Boot Webhook**
   Der `WebhookController` nimmt den Fehler unter `POST /api/webhook/error` entgegen und übergibt ihn an den `LlmService`.

3. **Analyse durch Claude (Anthropic API)**
   Der `LlmService` schickt fehlgeschlagenen Node, Fehlermeldung und Original-Workflow-JSON an Claude. Das Antwortformat ist über *Structured Outputs* fest vorgegeben. Claude liefert:
   - eine **Diagnose** in einfacher Sprache,
   - den **Ort der Ursache**:
     - `WORKFLOW`: durch Ändern von Nodes behebbar
     - `EXTERNAL`: Ursache außerhalb des Workflows, z. B. ein abgelaufener API-Schlüssel oder ein nicht erreichbarer Dienst
   - **1 bis 3 Lösungsvorschläge**. Jeder hat einen Titel, eine Beschreibung und eine **Schritt-für-Schritt-Anleitung** zur manuellen Behebung. Wenn möglich, enthält er zusätzlich die **geänderten Nodes** für eine automatische Reparatur.

   Das Backend setzt die geänderten Nodes in eine Kopie des Original-Workflows ein. Dabei gilt:
   - `id`, `name`, `type`, `typeVersion`, `position`, `credentials` und `webhookId` werden immer aus dem Original übernommen.
   - Neue Nodes und geänderte Verbindungen sind nicht erlaubt.
   - Ist eine Änderung ungültig oder liegt die Ursache außerhalb des Workflows (`EXTERNAL`), enthält der Vorschlag nur die Anleitung.
   - Die Vorschläge werden zufällig gemischt, damit ihre Position die Wahl nicht beeinflusst.

4. **Human-in-the-Loop React-Dashboard**
   Aus Fehler und Analyse entsteht ein `HealingIncident` mit Status `PENDING`. Schlägt die Analyse fehl, bekommt er den Status `FAILED`. Das Dashboard fragt die Incidents alle 5 Sekunden ab und zeigt:
   - eine Incident-Liste mit Filtern (*Alle* / *Pending* / *Bearbeitet*),
   - Workflow-Name, fehlgeschlagenen Node und Fehlermeldung,
   - die Diagnose der KI und die Lösungsvorschläge.

   Für den gewählten Vorschlag entscheidet der Nutzer:
   - **Selbst reparieren:** Er behebt den Fehler in n8n anhand der Anleitung und klickt *Erledigt, selbst behoben*. Status → `RESOLVED_MANUALLY`.
   - **Automatisch reparieren:** Er prüft die Änderungen in einer **Side-by-Side-JSON-Diff-Ansicht** und klickt *Reparatur freigeben*. Status → `APPROVED`, siehe Schritt 5.
   - **Alle verwerfen:** Er lehnt alle Vorschläge ab. Status → `REJECTED`.

   Jede Entscheidung wird für die Auswertung der Nutzerstudie in `studien_ergebnisse.csv` protokolliert.

5. **Zurückschreiben nach n8n**
   Bei der Freigabe schreibt der `N8nApiService` den reparierten Workflow über die n8n-API (`PUT /api/v1/workflows/{id}`) zurück. Ist der Workflow aktiv, veröffentlicht n8n die neue Fassung automatisch, sodass die nächste Ausführung bereits mit der Reparatur läuft. Die vorherige Fassung bleibt in der Versionshistorie von n8n erhalten.
   - Vorher vergleicht das Backend die `versionId` des Workflows mit der zum Zeitpunkt des Fehlers. Wurde der Workflow in n8n inzwischen geändert, wird nichts geschrieben (`409`), damit diese Änderung nicht überschrieben wird.
   - Lehnt n8n die Änderung ab oder ist n8n nicht erreichbar, antwortet das Backend mit `502`. Der Incident bleibt `PENDING`, die Freigabe kann wiederholt werden.
   - Der Status wird erst nach erfolgreichem Zurückschreiben auf `APPROVED` gesetzt.

---

## 2. Tech-Stack

| Bereich | Technologie | Zweck |
|---|---|---|
| Backend | **Java 17**, **Spring Boot**  | Webhook-Empfang, REST-API |
| Build (Backend) | Maven (Wrapper `./mvnw` enthalten) | Build & Start |
| LLM | **Claude Opus 5.5** über das **Anthropic Java SDK** (`anthropic-java`) | Fehleranalyse, Lösungsvorschläge mit Anleitung und automatischer Reparatur |
| Frontend | **React** + TypeScript | Human-in-the-Loop Review-Dashboard |
| Build (Frontend) | **Vite** | Dev-Server & Bundling |
| Styling | **Tailwind CSS**, lucide-react (Icons) | UI |
| Diff | `diff` (npm) | Zeilenweiser Vergleich Original ↔ Reparatur |
| Workflow-Plattform | **n8n** | Simulation fehleranfälliger Geschäftsprozesse, Error Trigger, Public API zum Zurückschreiben der Reparatur |
| Infrastruktur | **Docker**, Docker Compose | Lokaler Betrieb von n8n |

---

## 3. Voraussetzungen & Installation

### Voraussetzungen

| Software | Version | Prüfen mit |
|---|---|---|
| Java JDK | 17 oder neuer | `java -version` |
| Node.js | 20.19+ bzw. 22.12+ (von Vite vorausgesetzt) | `node -v` |
| npm | wird mit Node.js installiert | `npm -v` |
| Anthropic API-Key | – | erstellen in der [Claude Console](https://console.anthropic.com) |
| n8n API-Key | – | erstellen in n8n unter *Settings → n8n API* (nach Schritt 3) |
| Docker inkl. Compose | aktuelle Version (für n8n) | `docker compose version` |

Maven muss nicht separat installiert sein – das Projekt bringt den Maven Wrapper (`mvnw`) mit.

### Schritt 1: Repository klonen

```bash
git clone https://github.com/a-almasalmeh/n8n-self-healing-agent.git
cd n8n-self-healing-agent
```

### Schritt 2: API-Keys hinterlegen

Das Backend braucht zwei Schlüssel: den Anthropic API-Key für die Fehleranalyse und einen n8n API-Key, um freigegebene Reparaturen nach n8n zurückzuschreiben. Damit sie nicht im Repository landen, werden sie in der lokalen Datei `src/main/resources/application-local.properties` abgelegt, die in `.gitignore` ausgeschlossen ist:

```properties
anthropic.api.key=sk-ant-...
n8n.api.url=http://localhost:5678/api/v1
n8n.api.key=...
```

Den n8n API-Key gibt es erst, wenn n8n läuft (Schritt 3). Er wird in n8n unter *Settings → n8n API* erstellt und danach hier eingetragen.

`application.properties` bindet diese Datei über `spring.config.import=optional:file:src/main/resources/application-local.properties` ein. Da der Pfad relativ ist, muss das Backend **aus dem Hauptverzeichnis des Repositorys** gestartet werden – sonst fehlen die Schlüssel und der Start schlägt fehl. Das gilt auch, wenn einer der drei Einträge fehlt.



### Schritt 3: n8n mit Docker Compose starten

Im Hauptverzeichnis liegt eine `docker-compose.yml`, die n8n als Container `n8n-prototype` startet (Port `5678`, Zeitzone `Europe/Berlin`, persistente Daten im Volume `n8n_data`):

```bash
docker compose up -d
```

Anschließend ist n8n unter <http://localhost:5678> erreichbar. Stoppen mit `docker compose down` (die Workflows bleiben im Volume erhalten).

**Error Workflow einrichten:**

1. Neuen Workflow anlegen, der mit einem **Error Trigger**-Node beginnt.
2. Das vollständige Workflow-JSON des fehlgeschlagenen Workflows laden (z. B. mit dem **n8n**-Node → *Workflow* → *Get*, ID aus `{{ $json.workflow.id }}`).
3. Einen **HTTP Request**-Node anhängen:
   - Methode: `POST`
   - URL: `http://host.docker.internal:8080/api/webhook/error`
     (n8n läuft im Container, das Backend auf dem Host)
   - Body (JSON), z. B.:
     ```js
     {
       "workflow_id": "{{ $('Error Trigger').item.json.workflow.id }}",
       "failed_node": "{{ $('Error Trigger').item.json.execution.lastNodeExecuted }}",
       "error_message": "{{ $('Error Trigger').item.json.execution.error.message }}",
       "workflow": {{ JSON.stringify($json) }}
     }
     ```
4. *optionaler Schritt:* Am Ende einen Benachrichtigungs-Node anhängen, z. B. **Telegram** → *Send Message*, um bei jedem neuen Incident informiert zu werden und ihn im Dashboard zu prüfen.
5. Im zu überwachenden Workflow unter *Settings → Error Workflow* diesen Error Workflow auswählen.

> **Hinweis:** `host.docker.internal` funktioniert unter Docker Desktop (macOS/Windows) direkt. Unter Linux muss dem n8n-Service in der `docker-compose.yml` zusätzlich `extra_hosts: ["host.docker.internal:host-gateway"]` hinzugefügt werden.

### Schritt 4: Backend starten (Spring Boot)

Im Hauptverzeichnis des Repositorys:

```bash
./mvnw spring-boot:run
```

Unter Windows:

```bat
mvnw.cmd spring-boot:run
```

Das Backend läuft anschließend auf <http://localhost:8080>.
Schnelltest:

```bash
curl http://localhost:8080/api/webhook/incidents
# → []
```

### Schritt 5: Frontend starten (React-Dashboard)

```bash
cd frontend
npm install
npm run dev
```

Das Dashboard ist danach unter <http://localhost:5173> erreichbar. Es erwartet das Backend unter `http://localhost:8080/api/webhook` (konfiguriert in `frontend/src/App.tsx`, Konstante `API_BASE`).

### Schritt 6: Ende-zu-Ende testen (ohne n8n)

Ein Fehler-Event lässt sich auch direkt per `curl` simulieren:

```bash
curl -X POST http://localhost:8080/api/webhook/error \
  -H "Content-Type: application/json" \
  -d '{
    "workflow_id": "demo-123",
    "failed_node": "HTTP Request",
    "error_message": "The resource you are requesting could not be found (404)",
    "workflow": {
      "name": "Demo Workflow",
      "nodes": [
        {
          "name": "HTTP Request",
          "type": "n8n-nodes-base.httpRequest",
          "parameters": { "url": "https://api.example.com/v1/userz" }
        }
      ],
      "connections": {}
    }
  }'
```

Nach der Antwort des LLM erscheint der Incident im Dashboard mit Status **Pending** und kann dort geprüft werden.

> **Hinweis:** Die automatische Reparatur lässt sich bei diesem Test nicht freigeben. Der Workflow `demo-123` existiert in n8n nicht, deshalb meldet das Dashboard einen Fehler (`502`, n8n antwortet mit `404`). *Erledigt, selbst behoben* und *Alle verwerfen* funktionieren. Um das Zurückschreiben zu testen, wird ein echter fehlschlagender Workflow in n8n benötigt. Der Error Trigger startet nur bei automatischen Ausführungen, z. B. über einen Schedule Trigger, nicht beim manuellen Testen im Editor.

---

## 4. API-Endpunkte im Überblick

Basis-URL: `http://localhost:8080/api/webhook` (CORS für alle Origins freigegeben)

| Methode | Pfad | Beschreibung | Antwort |
|---|---|---|---|
| `POST` | `/error` | Nimmt einen Workflow-Fehler aus n8n entgegen, lässt Claude den Fehler analysieren und legt einen Incident an (`PENDING`, bei fehlgeschlagener Analyse `FAILED`). | `200` – `{ "incident_id", "status" }` |
| `GET` | `/incidents` | Liefert alle bisher erfassten Incidents. | `200` – Liste von `HealingIncident` |
| `POST` | `/incidents/{id}/approve` | Body `{ "proposal_id": "…" }`. Gibt die automatische Reparatur des gewählten Vorschlags frei und schreibt den reparierten Workflow nach n8n zurück (Status → `APPROVED`). | `200` – aktualisierter Incident · `400` – unbekannter Vorschlag oder keine automatische Reparatur · `404` – ID unbekannt · `409` – bereits entschieden oder Workflow in n8n inzwischen geändert · `502` – Fehler von n8n oder n8n nicht erreichbar (Incident bleibt `PENDING`) |
| `POST` | `/incidents/{id}/resolve-manually` | Body `{ "proposal_id": "…" }`. Markiert den Fehler als anhand der Anleitung des gewählten Vorschlags selbst behoben (Status → `RESOLVED_MANUALLY`). | `200` – aktualisierter Incident · `400` – unbekannter Vorschlag · `404` – ID unbekannt · `409` – bereits entschieden |
| `POST` | `/incidents/{id}/reject` | Ohne Body. Verwirft alle Vorschläge (Status → `REJECTED`). | `200` – aktualisierter Incident · `404` – ID unbekannt · `409` – bereits entschieden |

### Request-Body `POST /error`

```json
{
  "workflow_id": "string",
  "failed_node": "string",
  "error_message": "string",
  "workflow": { "...": "vollständiges n8n-Workflow-JSON" }
}
```

Schlägt die Analyse fehl, z. B. wegen eines API-Fehlers oder einer abgeschnittenen Antwort, wird trotzdem ein Incident angelegt. Er bekommt den Status `FAILED`, und die Fehlermeldung steht im Feld `error`.

### Datenmodell `HealingIncident`

```json
{
  "id": "UUID",
  "timestamp": "2026-10-21T08:00:00Z",
  "workflow_id": "string",
  "workflow_name": "string (Fallback: \"Unbenannter Workflow\")",
  "failed_node": "string",
  "error_message": "string",
  "original_workflow_json": { },
  "diagnosis": "string",
  "cause_location": "WORKFLOW | EXTERNAL",
  "proposals": [
    {
      "id": "UUID",
      "title": "string",
      "description": "string",
      "steps": ["string"],
      "automatic_repair_available": true,
      "repaired_workflow_json": { },
      "changed_node_names": ["string"],
      "position": 1
    }
  ],
  "error": "string | null",
  "status": "PENDING | APPROVED | RESOLVED_MANUALLY | REJECTED | FAILED",
  "selected_proposal_id": "UUID | null",
  "repair_mode": "AUTOMATIC | MANUAL | null",
  "startTime": 1761033600000,
  "resolvedTime": 1761033725000,
  "llmDurationMs": 18000
}
```

Einige Felder brauchen eine Erklärung:
- `repaired_workflow_json` ist `null`, wenn der Vorschlag nur eine Anleitung enthält.
- `position` ist die Stelle des Vorschlags im Dashboard nach dem zufälligen Mischen.
- `startTime`, `resolvedTime` und `llmDurationMs` sind Millisekunden und dienen der Zeitmessung für die Studie.

---

## 5. Projektstruktur

```
n8n-self-healing-agent/
├── docker-compose.yml              # Lokale n8n-Instanz
├── pom.xml                         # Maven-Konfiguration (Spring Boot, Java 17)
├── mvnw / mvnw.cmd                 # Maven Wrapper
├── src/main/java/de/workflow/n8nHealingAgent/
│   ├── N8nHealingAgentApplication.java
│   ├── controller/
│   │   └── WebhookController.java  # REST-Endpunkte, Entscheidungen, In-Memory-Incident-Speicher
│   ├── model/
│   │   ├── N8nWebhookPayload.java  # Eingehender Fehler aus n8n
│   │   ├── HealingIncident.java    # Fehler + Analyse + Vorschläge + Status + Zeitmessung
│   │   ├── RepairAnalysis.java     # Ergebnis der KI-Analyse (Diagnose, Ursache, Vorschläge)
│   │   └── RepairProposal.java     # Ein Vorschlag: Anleitung + optional reparierter Workflow
│   └── service/
│       ├── LlmService.java         # Prompt, Claude API, Einsetzen der geänderten Nodes
│       ├── N8nApiService.java      # n8n-API: Workflow lesen & Reparatur zurückschreiben
│       └── StudyLogService.java    # Protokoll der Entscheidungen in studien_ergebnisse.csv
├── src/main/resources/
│   ├── application.properties
│   └── application-local.properties  # API-Keys (nicht im Repository, siehe .gitignore)
└── frontend/                       # React-Dashboard (Vite + Tailwind CSS)
    ├── package.json
    ├── vite.config.ts
    └── src/
        ├── App.tsx                 # Incident-Liste, Filter, „Alle verwerfen“
        ├── ProposalSection.tsx     # Diagnose, Vorschläge, selbst oder automatisch reparieren
        ├── DiffView.tsx            # Diff-Ansicht Original ↔ Reparatur (eingeklappter Kontext)
        ├── jsonDiff.ts             # Zeilenweiser Side-by-Side-JSON-Diff
        └── types.ts                # TypeScript-Typen der Backend-Antworten
```

---

## 6. Aktueller Stand & Einschränkungen

Das Projekt ist noch in Entwicklung.

- **In-Memory-Speicherung:** Incidents werden nur im Arbeitsspeicher gehalten und gehen beim Neustart des Backends verloren.
- **Feste Konfiguration:** Modell (`claude-opus-5-5`), Effort und Token-Limit sowie die Backend-URL im Frontend sind im Code hinterlegt.
- **Externe API:** Workflow-Daten werden an die Anthropic API gesendet; jeder Reparaturversuch verursacht API-Kosten.
- **Synchrone Verarbeitung:** Der Aufruf von `POST /error` blockiert, bis das LLM geantwortet hat.
- **Zurückschreiben ohne Erfolgskontrolle:** Das Backend stellt sicher, dass die freigegebene Reparatur in n8n ankommt, prüft aber nicht, ob sie den Fehler behebt. Das zeigt erst die nächste Ausführung. Schlägt sie wieder fehl, entsteht ein neuer Incident.
