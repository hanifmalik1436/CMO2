package com.cmo2.ai.provider;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiModelTier;
import com.cmo2.ai.JsonSchemas;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** What each provider actually sends and how it reads the answer. */
class ProviderWireTest {

    private static final Map<String, Object> SCHEMA = JsonSchemas.object(Map.of(
            "objective", JsonSchemas.string(300, "One sentence")));
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    // ---- OpenAI ----------------------------------------------------------------------------

    @Test
    void openAiGetsAStrictJsonSchemaWithoutLocalOnlyLimits() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://openai.test/v1");
        MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(requestTo("https://openai.test/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andExpect(jsonPath("$.model").value("gpt-5"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content").value("plan it"))
                .andExpect(jsonPath("$.max_completion_tokens").value(16000))
                .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                .andExpect(jsonPath("$.response_format.json_schema.name").value("CYCLE_PLAN"))
                .andExpect(jsonPath("$.response_format.json_schema.strict").value(true))
                .andExpect(jsonPath("$.response_format.json_schema.schema.additionalProperties").value(false))
                .andExpect(jsonPath("$.response_format.json_schema.schema.properties.objective.maxLength").doesNotExist())
                .andRespond(withSuccess("""
                        {"model":"gpt-5-2026-08-07","choices":[{"message":{"content":"{\\"objective\\":\\"Grow\\"}","refusal":null}}],
                         "usage":{"prompt_tokens":120,"completion_tokens":30}}""", MediaType.APPLICATION_JSON));

        AiResult result = new OpenAiProvider("sk-test", builder).generate(
                new AiRequest("sys", "plan it", AiModelTier.STRATEGY, "CYCLE_PLAN", 4096).withJsonSchema(SCHEMA), "gpt-5");

        assertThat(result.text()).isEqualTo("{\"objective\":\"Grow\"}");
        assertThat(result.inputTokens()).isEqualTo(120);
        assertThat(result.outputTokens()).isEqualTo(30);
        assertThat(result.model()).isEqualTo("gpt-5-2026-08-07");
        mock.verify();
    }

    @Test
    void openAiGetsTheCustomerContextFirstAndReportsItsCachedTokens() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://openai.test/v1");
        MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(requestTo("https://openai.test/v1/chat/completions"))
                .andExpect(jsonPath("$.messages[0].content").value("CUSTOMER IDENTITY. Acme\n\nYou write posts."))
                .andRespond(withSuccess("""
                        {"model":"gpt-5","choices":[{"message":{"content":"ok","refusal":null}}],
                         "usage":{"prompt_tokens":1200,"completion_tokens":30,"prompt_tokens_details":{"cached_tokens":1024}}}""",
                        MediaType.APPLICATION_JSON));

        AiResult result = new OpenAiProvider("sk-test", builder).generate(
                new AiRequest("You write posts.", "write", AiModelTier.GENERATION, "STUDIO:X_POST", 4096)
                        .withContext("CUSTOMER IDENTITY. Acme"), "gpt-5");

        assertThat(result.inputTokens()).isEqualTo(176);   // 1200 sent, 1024 of them from the cache
        assertThat(result.cacheReadTokens()).isEqualTo(1024);
        assertThat(result.budgetTokens()).isEqualTo(176 + 30 + 103);
        mock.verify();
    }

    @Test
    void openAiTranscribesAudioSentAsAMultipartUpload() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://openai.test/v1");
        MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(requestTo("https://openai.test/v1/audio/transcriptions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andExpect(request -> assertThat(request.getHeaders().getContentType().toString()).startsWith("multipart/form-data"))
                .andExpect(request -> assertThat(((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString())
                        .contains("name=\"model\"").contains("whisper-1").contains("filename=\"memo.webm\""))
                .andRespond(withSuccess("{\"text\":\"We help owners regain control.\"}", MediaType.APPLICATION_JSON));

        AiResult result = new OpenAiProvider("sk-test", builder).transcribe(new byte[]{1, 2, 3}, "memo.webm", "audio/webm", "whisper-1");

        assertThat(result.text()).isEqualTo("We help owners regain control.");
        assertThat(result.model()).isEqualTo("whisper-1");
        mock.verify();
    }

    @Test
    void openAiRefusalsAndRejectedKeysAreErrors() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://openai.test/v1");
        MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(requestTo("https://openai.test/v1/chat/completions")).andRespond(withSuccess(
                "{\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"I can't help with that.\"}}]}", MediaType.APPLICATION_JSON));
        mock.expect(requestTo("https://openai.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        OpenAiProvider provider = new OpenAiProvider("sk-test", builder);
        AiRequest req = new AiRequest(null, "x", AiModelTier.GENERATION, "BLOG_POST", 100);

        assertThatThrownBy(() -> provider.generate(req, "gpt-5")).isInstanceOf(ApiException.class).hasMessageContaining("declined");
        assertThatThrownBy(() -> provider.generate(req, "gpt-5")).isInstanceOf(ApiException.class).hasMessageContaining("API key was rejected");
    }

    @Test
    void openAiErrorsCarryOpenAisOwnReasonAndTheModel() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://openai.test/v1");
        MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(requestTo("https://openai.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":{\"message\":\"The model `gpt-5-mini` does not exist\\nor you do not have access to it.\",\"code\":\"model_not_found\"}}"));
        mock.expect(requestTo("https://openai.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .body("<html>not json</html>"));
        OpenAiProvider provider = new OpenAiProvider("sk-test", builder);
        AiRequest req = new AiRequest(null, "x", AiModelTier.TRANSLATION, "TRANSLATION", 100);

        assertThatThrownBy(() -> provider.generate(req, "gpt-5-mini")).isInstanceOf(ApiException.class)
                .hasMessage("OpenAI returned 404 for model gpt-5-mini: The model `gpt-5-mini` does not exist or you do not have access to it.");
        assertThatThrownBy(() -> provider.generate(req, "gpt-5-mini")).isInstanceOf(ApiException.class)
                .hasMessage("OpenAI returned 404 for model gpt-5-mini");
    }

    // ---- Anthropic (real SDK against a local fake API) -------------------------------------

    private String startFakeAnthropic(String responseBody, AtomicReference<JsonNode> body, AtomicReference<String> beta)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            body.set(json.readTree(exchange.getRequestBody().readAllBytes()));
            beta.set(exchange.getRequestHeaders().getFirst("anthropic-beta"));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String message(String stopReason, String text) {
        return """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"thinking","thinking":"","signature":"sig"},{"type":"text","text":%s}],
                 "stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":200,"output_tokens":40}}""".formatted(new ObjectMapper().valueToTree(text).toString(), stopReason);
    }

    @Test
    void claudeGetsEffortStructuredOutputAndTheRefusalFallback() throws Exception {
        AtomicReference<JsonNode> body = new AtomicReference<>();
        AtomicReference<String> beta = new AtomicReference<>();
        String base = startFakeAnthropic(message("end_turn", "{\"objective\":\"Grow\"}"), body, beta);

        AiResult result = new AnthropicProvider("sk-ant-test", base, true).generate(
                new AiRequest("sys", "plan it", AiModelTier.STRATEGY, "CYCLE_PLAN", 4096).withJsonSchema(SCHEMA), "claude-opus-5-5");

        JsonNode sent = body.get();
        assertThat(sent.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(sent.path("max_tokens").asLong()).isEqualTo(16000);
        assertThat(sent.path("output_config").path("effort").asText()).isEqualTo("high");
        assertThat(sent.path("output_config").path("format").path("type").asText()).isEqualTo("json_schema");
        assertThat(sent.path("output_config").path("format").path("schema").path("additionalProperties").asBoolean(true)).isFalse();
        assertThat(sent.path("output_config").path("format").path("schema").path("properties").path("objective").has("maxLength")).isFalse();
        assertThat(sent.path("fallbacks").asText()).isEqualTo("default");
        assertThat(beta.get()).contains("server-side-fallback-2026-07-01");

        assertThat(result.text()).isEqualTo("{\"objective\":\"Grow\"}"); // thinking blocks are left out
        assertThat(result.inputTokens()).isEqualTo(200);
        assertThat(result.model()).isEqualTo("claude-opus-5-5");
    }

    @Test
    void claudeGetsTheCustomerContextAsACachedFirstSystemBlock() throws Exception {
        AtomicReference<JsonNode> body = new AtomicReference<>();
        String base = startFakeAnthropic("""
                {"id":"msg_2","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn","stop_sequence":null,
                 "usage":{"input_tokens":50,"output_tokens":20,"cache_read_input_tokens":3000,"cache_creation_input_tokens":0}}""",
                body, new AtomicReference<>());

        AiResult result = new AnthropicProvider("sk-ant-test", base, true).generate(
                new AiRequest("You are the analyst.", "read the week", AiModelTier.STRATEGY, "LEARNING", 4096)
                        .withContext("CUSTOMER IDENTITY. Acme"), "claude-opus-5-5");

        JsonNode system = body.get().path("system");
        assertThat(system.isArray()).isTrue();
        assertThat(system).hasSize(2);
        assertThat(system.get(0).path("text").asText()).isEqualTo("CUSTOMER IDENTITY. Acme");
        assertThat(system.get(0).path("cache_control").path("type").asText()).isEqualTo("ephemeral");
        assertThat(system.get(1).path("text").asText()).isEqualTo("You are the analyst.");
        assertThat(system.get(1).has("cache_control")).isFalse();

        assertThat(result.cacheReadTokens()).isEqualTo(3000);
        assertThat(result.cacheWriteTokens()).isZero();
        assertThat(result.totalTokens()).isEqualTo(3070);
        assertThat(result.budgetTokens()).isEqualTo(50 + 20 + 300);  // cache reads count a tenth
    }

    @Test
    void repeatedDataInTheUserPromptIsSentAsCachedBlocksWithTheSameText() throws Exception {
        AtomicReference<JsonNode> body = new AtomicReference<>();
        String base = startFakeAnthropic(message("end_turn", "ok"), body, new AtomicReference<>());
        String reviews = "DATA: reviews\nGreat service.";
        String earlier = "\n\nDATA: avatar (already written)\nMaria, 42.";
        String prompt = reviews + earlier + "\n\nWrite the market section.";

        new AnthropicProvider("sk-ant-test", base, true).generate(
                new AiRequest("You research markets.", prompt, AiModelTier.STRATEGY, "AVATAR:MARKET", 4096)
                        .withContext("CUSTOMER IDENTITY. Acme")
                        .withCacheBreaks(List.of(reviews.length(), reviews.length() + earlier.length())), "claude-opus-5-5");

        JsonNode content = body.get().path("messages").get(0).path("content");
        assertThat(content).hasSize(3);
        StringBuilder joined = new StringBuilder();
        content.forEach(b -> joined.append(b.path("text").asText()));
        assertThat(joined.toString()).isEqualTo(prompt);                 // the model reads exactly the same text
        assertThat(content.get(0).has("cache_control")).isFalse();      // found by the API's look-back
        assertThat(content.get(1).path("cache_control").path("type").asText()).isEqualTo("ephemeral");
        assertThat(content.get(2).path("text").asText()).isEqualTo("\n\nWrite the market section.");
        assertThat(content.get(2).has("cache_control")).isFalse();
        // The identity block is still the first, cached system block: two cache points in all.
        assertThat(body.get().path("system").get(0).path("cache_control").path("type").asText()).isEqualTo("ephemeral");
    }

    @Test
    void aPromptWithoutCacheBreaksIsSentAsPlainText() throws Exception {
        AtomicReference<JsonNode> body = new AtomicReference<>();
        String base = startFakeAnthropic(message("end_turn", "ok"), body, new AtomicReference<>());

        new AnthropicProvider("sk-ant-test", base, true).generate(
                new AiRequest(null, "Hello", AiModelTier.GENERATION, "EMAIL", 4096), "claude-opus-5-5");

        assertThat(body.get().path("messages").get(0).path("content").asText()).isEqualTo("Hello");
    }

    @Test
    void cacheBreaksMustBeAscendingPositionsInsideThePrompt() {
        AiRequest r = new AiRequest(null, "abcdef", AiModelTier.GENERATION, "EMAIL", 100);
        assertThatThrownBy(() -> r.withCacheBreaks(List.of(3, 2))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> r.withCacheBreaks(List.of(0))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> r.withCacheBreaks(List.of(7))).isInstanceOf(IllegalArgumentException.class);
        assertThat(r.withCacheBreaks(List.of(2, 6)).userBlocks()).containsExactly("ab", "cdef");
        assertThat(r.withCacheBreaks(List.of(2)).withUserPrompt("x").cacheBreaks()).isEmpty();
    }

    private static String batch(String status) {
        return """
                {"id":"msgbatch_9","type":"message_batch","processing_status":"%s",
                 "request_counts":{"processing":%d,"succeeded":%d,"errored":0,"canceled":0,"expired":0},
                 "created_at":"2026-12-15T10:00:00Z","expires_at":"2026-12-16T10:00:00Z",
                 "ended_at":%s,"archived_at":null,"cancel_initiated_at":null,"results_url":%s}"""
                .formatted(status, "ended".equals(status) ? 0 : 1, "ended".equals(status) ? 1 : 0,
                        "ended".equals(status) ? "\"2026-12-15T10:05:00Z\"" : "null",
                        "ended".equals(status) ? "\"RESULTS\"" : "null");
    }

    @Test
    void claudeBatchesSendTheSameRequestAndReadTheAnswerWhenTheBatchEnds() throws Exception {
        AtomicReference<JsonNode> created = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/v1/messages/batches", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String out;
            if ("POST".equals(exchange.getRequestMethod())) {
                created.set(json.readTree(exchange.getRequestBody().readAllBytes()));
                out = batch("in_progress");
            } else if (path.endsWith("/results")) {
                out = "{\"custom_id\":\"other\",\"result\":{\"type\":\"expired\"}}\n"
                        + "{\"custom_id\":\"cmo2-7-LEARNING-1\",\"result\":{\"type\":\"succeeded\",\"message\":"
                        + message("end_turn", "{\"objective\":\"Grow\"}").replace("\n", " ") + "}}\n";
            } else {
                out = checks.incrementAndGet() == 1 ? batch("in_progress")
                        : batch("ended").replace("RESULTS", base + "/v1/messages/batches/msgbatch_9/results");
            }
            byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", path.endsWith("/results") ? "application/binary" : "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        AnthropicProvider provider = new AnthropicProvider("sk-ant-test", base, true);
        AiRequest request = new AiRequest("You are the analyst.", "read the week", AiModelTier.STRATEGY, "LEARNING", 4096)
                .withContext("CUSTOMER IDENTITY. Acme").withJsonSchema(SCHEMA);

        assertThat(provider.submitBatch("cmo2-7-LEARNING-1", request, "claude-opus-5-5")).isEqualTo("msgbatch_9");

        JsonNode sent = created.get().path("requests").get(0);
        assertThat(sent.path("custom_id").asText()).isEqualTo("cmo2-7-LEARNING-1");
        JsonNode params = sent.path("params");
        // The same request a live call sends: model, effort, structured output, cached identity block.
        assertThat(params.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(params.path("output_config").path("effort").asText()).isEqualTo("high");
        assertThat(params.path("output_config").path("format").path("type").asText()).isEqualTo("json_schema");
        assertThat(params.path("system").get(0).path("text").asText()).isEqualTo("CUSTOMER IDENTITY. Acme");
        assertThat(params.path("system").get(0).path("cache_control").path("type").asText()).isEqualTo("ephemeral");
        assertThat(params.path("messages").get(0).path("content").asText()).isEqualTo("read the week");
        assertThat(params.has("fallbacks")).isFalse();

        BatchingAiProvider.BatchPoll first = provider.pollBatch("msgbatch_9", "cmo2-7-LEARNING-1");
        assertThat(first.state()).isEqualTo(BatchingAiProvider.BatchState.PENDING);

        BatchingAiProvider.BatchPoll done = provider.pollBatch("msgbatch_9", "cmo2-7-LEARNING-1");
        assertThat(done.state()).isEqualTo(BatchingAiProvider.BatchState.SUCCEEDED);
        assertThat(done.result().text()).isEqualTo("{\"objective\":\"Grow\"}");
        assertThat(done.result().inputTokens()).isEqualTo(200);
        assertThat(done.result().outputTokens()).isEqualTo(40);
    }

    @Test
    void translationRunsAtLowEffortAndTheFallbackCanBeTurnedOff() throws Exception {
        AtomicReference<JsonNode> body = new AtomicReference<>();
        AtomicReference<String> beta = new AtomicReference<>();
        String base = startFakeAnthropic(message("end_turn", "Hola"), body, beta);

        new AnthropicProvider("sk-ant-test", base, false).generate(
                new AiRequest(null, "Hello", AiModelTier.TRANSLATION, "TRANSLATION", 4096), "claude-haiku-5-5");

        assertThat(body.get().path("output_config").path("effort").asText()).isEqualTo("low");
        assertThat(body.get().has("fallbacks")).isFalse();
        assertThat(body.get().path("output_config").has("format")).isFalse();
    }

    @Test
    void aRefusalIsAnErrorNotEmptyText() throws Exception {
        String base = startFakeAnthropic(message("refusal", ""), new AtomicReference<>(), new AtomicReference<>());

        assertThatThrownBy(() -> new AnthropicProvider("sk-ant-test", base, true).generate(
                new AiRequest(null, "x", AiModelTier.GENERATION, "BLOG_POST", 100), "claude-opus-5-5"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Claude declined");
    }
}
