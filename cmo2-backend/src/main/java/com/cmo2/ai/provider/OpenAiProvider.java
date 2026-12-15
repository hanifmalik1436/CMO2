package com.cmo2.ai.provider;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.JsonSchemas;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI's Chat Completions API, for content generation and translation by default (CLAUDE.md §10).
 * Selected by {@link com.cmo2.ai.AiRouter} when {@code cmo2.ai.openai.api-key} is set. A JSON schema
 * on the request becomes {@code response_format: json_schema} in strict mode.
 */
@Component
public class OpenAiProvider implements AiProvider {

    private final String apiKey;
    private final RestClient client;

    @Autowired
    public OpenAiProvider(@Value("${cmo2.ai.openai.api-key:}") String apiKey,
                          @Value("${cmo2.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl) {
        this(apiKey, RestClient.builder().baseUrl(baseUrl));
    }

    OpenAiProvider(String apiKey, RestClient.Builder builder) {
        this.apiKey = apiKey;
        this.client = builder.build();
    }

    @Override
    public String name() {
        return "openai";
    }

    @Override
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public AiResult generate(AiRequest request, String modelId) {
        if (!isConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI provider 'openai' selected but cmo2.ai.openai.api-key is not set");
        }
        JsonNode response;
        try {
            response = client.post().uri("/chat/completions")
                    .headers(h -> h.setBearerAuth(apiKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body(request, modelId))
                    .retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new ApiException(status == 429 ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY,
                    "OpenAI returned " + status + " for model " + modelId + reason(e));
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not reach OpenAI: " + e.getMessage());
        }
        if (response == null) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "OpenAI returned an empty response");
        }
        JsonNode message = response.path("choices").path(0).path("message");
        String refusal = message.path("refusal").asText(null);
        if (refusal != null && !refusal.isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "OpenAI declined this request: " + refusal);
        }
        JsonNode usage = response.path("usage");
        // prompt_tokens includes the cached part; OpenAI caches long prefixes by itself, at no extra charge.
        long cached = usage.path("prompt_tokens_details").path("cached_tokens").asLong(0);
        long prompt = usage.path("prompt_tokens").asLong(0);
        return new AiResult(message.path("content").asText(""), Math.max(0, prompt - cached),
                usage.path("completion_tokens").asLong(0), response.path("model").asText(modelId), cached, 0);
    }

    /**
     * Speech to text through {@code /audio/transcriptions}. The audio is sent once and not kept by
     * CMO². Token usage is read when the model reports it (whisper-1 doesn't; it's billed by the minute).
     */
    @Override
    public AiResult transcribe(byte[] audio, String filename, String mimeType, String modelId) {
        if (!isConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI provider 'openai' selected but cmo2.ai.openai.api-key is not set");
        }
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("model", modelId);
        form.add("response_format", "json");
        form.add("file", new ByteArrayResource(audio) {
            @Override
            public String getFilename() {
                return filename == null || filename.isBlank() ? "recording.webm" : filename;
            }
        });
        JsonNode response;
        try {
            response = client.post().uri("/audio/transcriptions")
                    .headers(h -> h.setBearerAuth(apiKey))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new ApiException(status == 429 ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY,
                    "OpenAI couldn't transcribe the audio (" + status + reason(e) + ")");
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not reach OpenAI: " + e.getMessage());
        }
        if (response == null || response.path("text").asText("").isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "No speech was found in the recording");
        }
        JsonNode usage = response.path("usage");
        return new AiResult(response.path("text").asText(), usage.path("input_tokens").asLong(0),
                usage.path("output_tokens").asLong(0), modelId);
    }

    Map<String, Object> body(AiRequest request, String modelId) {
        List<Map<String, String>> messages = new ArrayList<>();
        // The customer context comes first, so OpenAI's automatic prefix cache can reuse it across calls.
        String system = request.fullSystemPrompt();
        if (system != null) {
            messages.add(Map.of("role", "system", "content", system));
        }
        messages.add(Map.of("role", "user", "content", request.userPrompt()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelId);
        body.put("messages", messages);
        // Reasoning models count their reasoning in this limit too, so keep it generous.
        body.put("max_completion_tokens", Math.max(16_000, request.maxTokens()));
        if (request.jsonSchema() != null) {
            body.put("response_format", Map.of("type", "json_schema", "json_schema", Map.of(
                    "name", schemaName(request.kind()),
                    "strict", true,
                    "schema", JsonSchemas.forProvider(request.jsonSchema()))));
        }
        return body;
    }

    /** OpenAI schema names allow only letters, digits, underscores and dashes (max 64). */
    static String schemaName(String kind) {
        String name = (kind == null || kind.isBlank() ? "answer" : kind).replaceAll("[^A-Za-z0-9_-]", "_");
        return name.length() <= 64 ? name : name.substring(0, 64);
    }

    /**
     * OpenAI's own explanation from an error response ({@code error.message}, e.g. "The model
     * `gpt-5` does not exist or you do not have access to it."), flattened and shortened.
     */
    private static final ObjectMapper ERROR_JSON = new ObjectMapper();

    static String reason(RestClientResponseException e) {
        String message = null;
        try {
            JsonNode body = ERROR_JSON.readTree(e.getResponseBodyAsString());
            message = body == null ? null : body.path("error").path("message").asText(null);
        } catch (Exception ignored) {
            // not JSON: fall back to the status alone
        }
        if (message == null || message.isBlank()) {
            return e.getStatusCode().value() == 401 ? ": the API key was rejected" : "";
        }
        String flat = message.replaceAll("\\s+", " ").strip();
        return ": " + (flat.length() > 300 ? flat.substring(0, 300) + "…" : flat);
    }
}
