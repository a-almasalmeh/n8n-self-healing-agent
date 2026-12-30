package de.workflow.n8nHealingAgent.controller;

import de.workflow.n8nHealingAgent.model.HealingIncident;
import de.workflow.n8nHealingAgent.model.N8nWebhookPayload;
import de.workflow.n8nHealingAgent.model.RepairAnalysis;
import de.workflow.n8nHealingAgent.model.RepairProposal;
import de.workflow.n8nHealingAgent.service.LlmService;
import de.workflow.n8nHealingAgent.service.N8nApiService;
import de.workflow.n8nHealingAgent.service.StudyLogService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

@RestController
@RequestMapping("/api/webhook")
@CrossOrigin(origins = "*")
public class WebhookController {

    /** Request-Body für approve und resolve-manually: welcher Vorschlag gewählt wurde. */
    public record ProposalChoice(String proposal_id) {}

    private final LlmService llmService;
    private final StudyLogService studyLogService;
    private final N8nApiService n8nApiService;
    private final List<HealingIncident> incidents = new CopyOnWriteArrayList<>();

    public WebhookController(LlmService llmService, StudyLogService studyLogService, N8nApiService n8nApiService) {
        this.llmService = llmService;
        this.studyLogService = studyLogService;
        this.n8nApiService = n8nApiService;
    }

    @PostMapping("/error")
    public ResponseEntity<Map<String, Object>> receiveN8nError(@RequestBody N8nWebhookPayload n8nError) {

        long errorArrivalTime = System.currentTimeMillis();

        System.out.println("Workflow ID " + n8nError.getWorkflow_id());
        System.out.println("Fehler in Knoten " + n8nError.getFailed_node());
        System.out.println("Fehlermeldung " + n8nError.getError_message());
        System.out.println(n8nError.getWorkflow().toString());

        long bevorAi = System.currentTimeMillis();
        RepairAnalysis analysis = llmService.analyzeError(n8nError);
        long afterAi = System.currentTimeMillis();

        HealingIncident incident = new HealingIncident(n8nError, analysis);
        incident.setStartTime(errorArrivalTime);
        incident.setLlmDurationMs(afterAi - bevorAi);
        incidents.add(incident);

        // n8n wertet die Antwort nicht aus, eine kurze Bestätigung genügt
        return ResponseEntity.ok(Map.of("incident_id", incident.getId(), "status", incident.getStatus()));
    }

    @GetMapping("/incidents")
    public List<HealingIncident> getIncidents() {
        return incidents;
    }

    /** Automatische Reparatur des gewählten Vorschlags freigeben. */
    @PostMapping("/incidents/{id}/approve")
    public ResponseEntity<?> approveIncident(@PathVariable String id, @RequestBody ProposalChoice choice) {
        return decide(id, choice, "APPROVED", "AUTOMATIC");
    }

    /** Die Person hat den Fehler anhand der Anleitung des gewählten Vorschlags selbst behoben. */
    @PostMapping("/incidents/{id}/resolve-manually")
    public ResponseEntity<?> resolveManually(@PathVariable String id, @RequestBody ProposalChoice choice) {
        return decide(id, choice, "RESOLVED_MANUALLY", "MANUAL");
    }

    /** Alle Vorschläge verwerfen. */
    @PostMapping("/incidents/{id}/reject")
    public ResponseEntity<?> rejectIncident(@PathVariable String id) {
        return decide(id, null, "REJECTED", null);
    }

    private ResponseEntity<?> decide(String id, ProposalChoice choice, String newStatus, String repairMode) {
        HealingIncident incident = incidents.stream()
                .filter(i -> i.getId().equals(id))
                .findFirst()
                .orElse(null);
        if (incident == null) {
            return ResponseEntity.notFound().build();
        }

        RepairProposal chosen = null;
        if (choice != null) {
            chosen = incident.findProposal(choice.proposal_id()).orElse(null);
            if (chosen == null) {
                return ResponseEntity.badRequest().body(Map.of("error", "Unbekannter Vorschlag"));
            }
            if ("AUTOMATIC".equals(repairMode) && !chosen.isAutomatic_repair_available()) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", "Für diesen Vorschlag gibt es keine automatische Reparatur"));
            }
        }

        String proposalId = chosen == null ? null : chosen.getId();

        // Gleicher Lock wie in HealingIncident.resolve(): Während zurückgeschrieben wird,
        // wartet ein zweiter Klick auf dasselbe Incident (z. B. "Verwerfen"), bis das Ergebnis feststeht.
        synchronized (incident) {
            if (!"PENDING".equals(incident.getStatus())) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "Incident wurde bereits entschieden (Status: " + incident.getStatus() + ")"));
            }
            if ("AUTOMATIC".equals(repairMode)) {
                ResponseEntity<?> writeBackError = writeBackToN8n(incident, chosen);
                if (writeBackError != null) {
                    return writeBackError; // Incident bleibt PENDING, die Freigabe kann wiederholt werden
                }
            }
            incident.resolve(newStatus, proposalId, repairMode, System.currentTimeMillis());
        }

        studyLogService.logDecision(incident, chosen);
        return ResponseEntity.ok(incident);
    }

    /**
     * Schreibt den reparierten Workflow des gewählten Vorschlags nach n8n zurück.
     * Gibt {@code null} zurück, wenn es geklappt hat, sonst die Fehlerantwort fürs Dashboard.
     */
    private ResponseEntity<?> writeBackToN8n(HealingIncident incident, RepairProposal chosen) {
        String workflowId = incident.getWorkflow_id();
        try {
            // Wurde der Workflow seit dem Fehler in n8n geändert, würde das Zurückschreiben diese Änderung überschreiben.
            // Ohne versionId (z. B. beim Test per curl) wird nicht geprüft.
            Map<String, Object> original = incident.getOriginal_workflow_json();
            Object versionAtError = original == null ? null : original.get("versionId");
            if (versionAtError != null) {
                Map<String, Object> current = n8nApiService.getWorkflow(workflowId);
                Object currentVersion = current == null ? null : current.get("versionId");
                if (!versionAtError.equals(currentVersion)) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error",
                            "Der Workflow wurde in n8n geändert, seit der Fehler aufgetreten ist. "
                                    + "Die Reparatur wurde nicht übernommen."));
                }
            }

            n8nApiService.updateWorkflow(workflowId, chosen.getRepaired_workflow_json());
            System.out.println("Reparatur nach n8n zurückgeschrieben: Workflow " + incident.getWorkflow_name());
            return null;
        } catch (RestClientResponseException e) {
            // n8n hat geantwortet, aber mit einem Fehlercode (z. B. 401 falscher Schlüssel, 404 unbekannte ID, 400 ungültiger Workflow)
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error",
                    "n8n hat mit einem Fehler geantwortet (HTTP " + e.getStatusCode().value() + "): "
                            + e.getResponseBodyAsString()));
        } catch (RestClientException e) {
            // keine Antwort von n8n, z. B. weil der Container nicht läuft
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error",
                    "Verbindung zu n8n fehlgeschlagen: " + e.getMessage()));
        }
    }
}
