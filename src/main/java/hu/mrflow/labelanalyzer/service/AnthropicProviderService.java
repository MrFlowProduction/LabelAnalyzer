package hu.mrflow.labelanalyzer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import hu.mrflow.labelanalyzer.config.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * AI provider implementation for Anthropic Claude.
 */
public class AnthropicProviderService implements AiProviderService {

    private final AppConfig config = AppConfig.getInstance();
    private final ObjectMapper mapper = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(AnthropicProviderService.class);

    @Override
    public String analyze(String systemPrompt,
                          String oldDecision,
                          String newDecision,
                          String labelText) throws Exception {

        log.info("Start Analyze by Anthropic");

        AppConfig.AiProvider provider = AppConfig.AiProvider.ANTHROPIC;
        String apiKey   = config.getApiKey(provider);
        String endpoint = config.getEndpoint(provider);
        String model    = config.getModel(provider);

        if (apiKey == null || apiKey.isBlank()) {
            log.error("Anthropic API key is not configured.");
            throw new IllegalStateException("Anthropic API key is not configured.");
        }

        String userContent = buildUserContent(oldDecision, newDecision, labelText);

        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", model);
        requestBody.put("max_tokens", 8192);
        requestBody.put("temperature", 0);
        requestBody.put("system", systemPrompt);
        requestBody.put("messages", List.of(
                Map.of("role", "user", "content", userContent)
        ));

        String json = mapper.writeValueAsString(requestBody);
        log.debug("Request JSON for Anthropic: " + json);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type",      "application/json")
                .header("x-api-key",         apiKey)
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            log.error("Anthropic API error " + response.statusCode() + ": " + response.body());
            throw new RuntimeException("Anthropic API error " + response.statusCode() + ": " + response.body());
        }

        var responseJson = mapper.readTree(response.body());
        log.debug("Response JSON from Anthropic: " + responseJson);
        return responseJson
                .path("content").get(0)
                .path("text")
                .asText();
    }

    private String buildUserContent(String oldDecision, String newDecision, String labelText) {
        return """
            === RÉGI HATÁROZAT ===
            %s
            
            === ÚJ HATÁROZAT ===
            %s
            
            === JELENLEGI CÍMKESZÖVEG ===
            %s
            """.formatted(oldDecision, newDecision, labelText);
    }
}
