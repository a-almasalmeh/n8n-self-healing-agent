package de.workflow.n8nHealingAgent.model;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Ein Lösungsvorschlag der KI.
 *
 * Jeder Vorschlag enthält eine Schritt-für-Schritt-Anleitung, mit der Nutzende den Fehler selbst beheben können.
 * Lässt sich der Fehler durch Ändern bestehender Nodes beheben, enthält er zusätzlich den automatisch
 * reparierten Workflow ({@code repaired_workflow_json}). Sonst ist dieses Feld {@code null}.
 *
 * Die Getter heißen bewusst snake_case, damit das JSON für das Dashboard dieselben Feldnamen hat.
 */
public class RepairProposal {
    private final String id;
    private final String title;
    private final String description;
    private final List<String> steps;
    private final Map<String, Object> repaired_workflow_json;
    private final List<String> changed_node_names;
    private final int llmRank;
    private int position;

    public RepairProposal(String title, String description, List<String> steps,
                          Map<String, Object> repairedWorkflow, List<String> changedNodeNames, int llmRank) {
        this.id = UUID.randomUUID().toString();
        this.title = title;
        this.description = description;
        this.steps = steps == null ? List.of() : List.copyOf(steps);
        this.repaired_workflow_json = repairedWorkflow;
        this.changed_node_names = changedNodeNames == null ? List.of() : List.copyOf(changedNodeNames);
        this.llmRank = llmRank;
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getSteps() {
        return steps;
    }

    public Map<String, Object> getRepaired_workflow_json() {
        return repaired_workflow_json;
    }

    public List<String> getChanged_node_names() {
        return changed_node_names;
    }

    public boolean isAutomatic_repair_available() {
        return repaired_workflow_json != null;
    }

    /** Position im Dashboard (1 = ganz links), nach dem zufälligen Mischen. */
    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    /**
     * Reihenfolge, in der die KI den Vorschlag geliefert hat (1 = von der KI als bester eingeschätzt).
     * Bewusst kein Getter: Der Wert geht nur ins Studien-Log und nicht ans Dashboard.
     */
    public int llmRank() {
        return llmRank;
    }
}
