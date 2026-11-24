package de.workflow.n8nHealingAgent.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Ein eingegangener Fehlerfall mit der Analyse der KI und der Entscheidung der Nutzenden.
 *
 * Status: PENDING (wartet auf Entscheidung), APPROVED (automatische Reparatur freigegeben),
 * RESOLVED_MANUALLY (selbst behoben), REJECTED (alle Vorschläge verworfen), FAILED (KI-Analyse fehlgeschlagen).
 */
public class HealingIncident {
    private final String id;
    private final Instant timestamp;
    private final String workflow_id;
    private final String workflow_name;
    private final String failed_node;
    private final String error_message;
    private final Map<String, Object> original_workflow_json;
    private final String diagnosis;
    private final String cause_location;
    private final List<RepairProposal> proposals;
    private final String error;
    private volatile String status;
    private volatile String selected_proposal_id;
    private volatile String repair_mode;
    private long startTime;
    private volatile long resolvedTime;
    private long llmDurationMs;

    public HealingIncident(N8nWebhookPayload payload, RepairAnalysis analysis) {
        this.id = UUID.randomUUID().toString();
        this.timestamp = Instant.now();
        this.workflow_id = payload.getWorkflow_id();
        this.workflow_name = extractWorkflowName(payload.getWorkflow());
        this.failed_node = payload.getFailed_node();
        this.error_message = payload.getError_message();
        this.original_workflow_json = payload.getWorkflow();
        this.diagnosis = analysis.diagnosis();
        this.cause_location = analysis.causeLocation();
        this.proposals = analysis.proposals();
        this.error = analysis.error();
        this.status = analysis.isFailed() ? "FAILED" : "PENDING";
    }

    /**
     * Schließt den Incident ab. Gibt {@code false} zurück, wenn er nicht mehr PENDING ist.
     * {@code synchronized}, damit ein Incident auch bei zwei gleichzeitigen Klicks nur einmal entschieden wird.
     */
    public synchronized boolean resolve(String newStatus, String proposalId, String repairMode, long resolvedTime) {
        if (!"PENDING".equals(status)) {
            return false;
        }
        this.status = newStatus;
        this.selected_proposal_id = proposalId;
        this.repair_mode = repairMode;
        this.resolvedTime = resolvedTime;
        return true;
    }

    public Optional<RepairProposal> findProposal(String proposalId) {
        return proposals.stream().filter(p -> p.getId().equals(proposalId)).findFirst();
    }

    public String getId() {
        return id;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public String getWorkflow_id() {
        return workflow_id;
    }

    public String getWorkflow_name() {
        return workflow_name;
    }

    public String getFailed_node() {
        return failed_node;
    }

    public String getError_message() {
        return error_message;
    }

    public Map<String, Object> getOriginal_workflow_json() {
        return original_workflow_json;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public String getCause_location() {
        return cause_location;
    }

    public List<RepairProposal> getProposals() {
        return proposals;
    }

    public String getError() {
        return error;
    }

    public String getStatus() {
        return status;
    }

    public String getSelected_proposal_id() {
        return selected_proposal_id;
    }

    /** AUTOMATIC (KI-Reparatur freigegeben), MANUAL (selbst behoben) oder {@code null}. */
    public String getRepair_mode() {
        return repair_mode;
    }

    public long getStartTime() {
        return startTime;
    }

    public void setStartTime(long startTime) {
        this.startTime = startTime;
    }

    public long getResolvedTime() {
        return resolvedTime;
    }

    public long getLlmDurationMs() {
        return llmDurationMs;
    }

    public void setLlmDurationMs(long llmDurationMs) {
        this.llmDurationMs = llmDurationMs;
    }

    private static String extractWorkflowName(Map<String, Object> workflow) {
        if (workflow != null && workflow.get("name") instanceof String name && !name.isBlank()) {
            return name;
        }
        return "Unbenannter Workflow";
    }
}
