package de.workflow.n8nHealingAgent.model;

import java.util.List;

/**
 * Ergebnis der KI-Analyse eines Fehlers.
 *
 * @param diagnosis     Erklärung in einfacher Sprache, was passiert ist
 * @param causeLocation "WORKFLOW" (im Workflow behebbar) oder "EXTERNAL" (Ursache außerhalb, z. B. abgelaufener API-Schlüssel)
 * @param proposals     1–3 Lösungsvorschläge, bereits gemischt
 * @param error         Fehlermeldung, falls die Analyse fehlgeschlagen ist, sonst {@code null}
 */
public record RepairAnalysis(String diagnosis, String causeLocation, List<RepairProposal> proposals, String error) {

    public static RepairAnalysis failed(String error) {
        return new RepairAnalysis(null, null, List.of(), error);
    }

    public boolean isFailed() {
        return error != null;
    }
}
