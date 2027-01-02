package com.cmo2.integrations.manychat;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A customer's ManyChat account through ManyChat's Page API, with the account's API key (Settings →
 * API in ManyChat, Pro plan) as a Bearer token. Only bot fields are written: ManyChat has no API
 * for SMS broadcasts, so the owner sends those in ManyChat. The key is never logged.
 */
@Component
public class ManyChatClient {

    /** ManyChat sets at most this many bot fields in one request. */
    static final int FIELDS_PER_REQUEST = 20;

    private final RestClient client;

    @Autowired
    public ManyChatClient(@Value("${cmo2.manychat.url:https://api.manychat.com}") String url) {
        this(RestClient.builder().baseUrl(url));
    }

    ManyChatClient(RestClient.Builder builder) {
        this.client = builder.build();
    }

    /** What ManyChat says about the account, to confirm a key works. */
    public record PageInfo(String id, String name) {}

    /** A bot field: an account-wide value that broadcasts and flows can insert. */
    public record BotField(long id, String name, String type) {}

    public PageInfo pageInfo(String apiKey) {
        JsonNode data = call(apiKey, "GET", "/fb/page/getInfo", null).path("data");
        return new PageInfo(data.path("id").asText(null), data.path("name").asText(null));
    }

    public List<BotField> botFields(String apiKey) {
        List<BotField> out = new ArrayList<>();
        for (JsonNode f : call(apiKey, "GET", "/fb/page/getBotFields", null).path("data")) {
            out.add(new BotField(f.path("id").asLong(), f.path("name").asText(""), f.path("type").asText("")));
        }
        return out;
    }

    public void createTextBotField(String apiKey, String name, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", "text");
        body.put("description", description);
        call(apiKey, "POST", "/fb/page/createBotField", body);
    }

    /** Sets text bot fields by name, {@value #FIELDS_PER_REQUEST} per request. */
    public void setBotFields(String apiKey, Map<String, String> values) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (var e : values.entrySet()) {
            batch.add(Map.of("field_name", e.getKey(), "field_value", e.getValue()));
            if (batch.size() == FIELDS_PER_REQUEST) {
                call(apiKey, "POST", "/fb/page/setBotFields", Map.of("fields", List.copyOf(batch)));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) call(apiKey, "POST", "/fb/page/setBotFields", Map.of("fields", batch));
    }

    private JsonNode call(String apiKey, String method, String path, Object body) {
        JsonNode response;
        try {
            RestClient.RequestBodySpec req = client.method(org.springframework.http.HttpMethod.valueOf(method)).uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .accept(MediaType.APPLICATION_JSON);
            if (body != null) req.contentType(MediaType.APPLICATION_JSON).body(body);
            response = req.retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new ManyChatException(status == 401 || status == 403
                    ? "ManyChat rejected the API key (check it in ManyChat → Settings → API; the API needs a Pro plan)"
                    : "ManyChat returned " + status + message(e.getResponseBodyAsString()));
        } catch (Exception e) {
            throw new ManyChatException("Could not reach ManyChat: " + e.getMessage());
        }
        if (response == null) throw new ManyChatException("ManyChat returned an empty response");
        if (!"success".equals(response.path("status").asText("success"))) {
            throw new ManyChatException("ManyChat: " + response.path("message").asText("the request failed"));
        }
        return response;
    }

    private static String message(String body) {
        if (body == null || body.isBlank()) return "";
        int i = body.indexOf("\"message\":\"");
        if (i < 0) return "";
        int start = i + 11, end = body.indexOf('"', start);
        return end > start ? ": " + body.substring(start, Math.min(end, start + 200)) : "";
    }

    /** A ManyChat call that failed; the message is safe to show to the owner. */
    public static class ManyChatException extends RuntimeException {
        public ManyChatException(String message) {
            super(message);
        }
    }
}
