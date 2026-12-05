package de.workflow.n8nHealingAgent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Spricht mit der REST-API von n8n: Workflow lesen und reparierten Workflow zurückschreiben. */
@Service
public class N8nApiService {

    /** Nur diese Felder nimmt n8n beim Aktualisieren an. id, active, versionId usw. sind schreibgeschützt. */
    private static final List<String> WRITABLE_FIELDS =
            List.of("name", "nodes", "connections", "settings", "staticData");

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;

    public N8nApiService(@Value("${n8n.api.url}") String apiUrl,
                         @Value("${n8n.api.key}") String apiKey) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)     // n8n antwortet nicht auf den HTTP/2-Umschaltversuch
                .connectTimeout(Duration.ofSeconds(5))    // n8n nicht erreichbar → nach 5 s Fehler
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(30)); // keine Antwort → nach 30 s Fehler statt endlos warten

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(apiUrl)                          // http://localhost:5678/api/v1
                .defaultHeader("X-N8N-API-KEY", apiKey)   // bei jeder Anfrage mitschicken
                .build();
    }

    /** Holt die aktuelle Fassung des Workflows aus n8n. */
    public Map<String, Object> getWorkflow(String id) {
        return restClient.get()
                .uri("/workflows/{id}", id)
                .retrieve()
                .body(MAP_TYPE);
    }

    /** Schreibt den Workflow nach n8n zurück, mit nur den erlaubten Feldern. */
    public Map<String, Object> updateWorkflow(String id, Map<String, Object> workflow) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (String field : WRITABLE_FIELDS) {
            if (workflow.get(field) != null) {
                body.put(field, workflow.get(field));
            }
        }
        return restClient.put()
                .uri("/workflows/{id}", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(MAP_TYPE);
    }
}
