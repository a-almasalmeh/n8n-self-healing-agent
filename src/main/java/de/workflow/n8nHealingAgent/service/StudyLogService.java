package de.workflow.n8nHealingAgent.service;

import de.workflow.n8nHealingAgent.model.HealingIncident;
import de.workflow.n8nHealingAgent.model.RepairProposal;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Schreibt jede Entscheidung (Freigabe, selbst behoben, verworfen) als Zeile in studien_ergebnisse.csv.
 * Die Zeiten werden ab dem Eingang des Fehlers gemessen.
 */
@Service
public class StudyLogService {

    private static final Path CSV_FILE = Path.of("studien_ergebnisse.csv");
    private static final String HEADER = "id;failed_node;status;llm_duration_ms;total_duration_ms;"
            + "cause_location;proposal_count;chosen_position;chosen_llm_rank;repair_mode";

    /**
     * @param chosen gewählter Vorschlag, oder {@code null} wenn alle Vorschläge verworfen wurden
     */
    public synchronized void logDecision(HealingIncident incident, RepairProposal chosen) {
        long totalDuration = incident.getResolvedTime() - incident.getStartTime();
        String line = String.join(";",
                incident.getId(),
                clean(incident.getFailed_node()),
                incident.getStatus(),
                String.valueOf(incident.getLlmDurationMs()),
                String.valueOf(totalDuration),
                clean(incident.getCause_location()),
                String.valueOf(incident.getProposals().size()),
                chosen == null ? "" : String.valueOf(chosen.getPosition()),
                chosen == null ? "" : String.valueOf(chosen.llmRank()),
                clean(incident.getRepair_mode()));

        try {
            if (Files.notExists(CSV_FILE)) {
                Files.writeString(CSV_FILE, HEADER + "\n");
            }
            Files.writeString(CSV_FILE, line + "\n", StandardOpenOption.APPEND);
            System.out.println("STUDIEN-LOG GESPEICHERT: " + line);
        } catch (IOException e) {
            System.out.println("Fehler beim CSV-Speichern: " + e.getMessage());
        }
    }

    /** Verhindert, dass Semikolons oder Zeilenumbrüche (z. B. im Node-Namen) die CSV-Spalten verschieben. */
    private static String clean(String value) {
        return value == null ? "" : value.replace(';', ',').replace('\n', ' ').replace('\r', ' ');
    }
}
