package com.cmo2.ai.provider;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.batches.BatchCreateParams;
import com.anthropic.models.messages.batches.MessageBatch;
import com.anthropic.models.messages.batches.MessageBatchIndividualResponse;
import com.anthropic.models.messages.batches.MessageBatchResult;
import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiModelTier;
import com.cmo2.ai.JsonSchemas;
import com.cmo2.shared.exceptions.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Claude via the official Anthropic Java SDK. Selected by {@link com.cmo2.ai.AiRouter} (strategy by
 * default) when {@code cmo2.ai.api-key} is set; models per tier come from {@code cmo2.ai.model.*}.
 *
 * <ul>
 *   <li>Effort is set per task: high for strategy, medium for generation, low for translation
 *       (Claude Opus 5.5 always thinks and otherwise defaults to medium).</li>
 *   <li>A JSON schema on the request becomes {@code output_config.format} (structured output).</li>
 *   <li>The request's customer context is the first system block, marked for prompt caching, so
 *       every call for the same customer within a few minutes reads it from the cache. Prefixes
 *       below the model's minimum cacheable length are simply not cached.</li>
 *   <li>Server-side refusal fallback is on by default ({@code cmo2.ai.anthropic.refusal-fallback}): a
 *       request a safety classifier declines is retried by the API on another model. A refusal that
 *       still comes back is raised as an error rather than returned as empty text.</li>
 *   <li>Scheduled Strange Loop cycles send their strategy calls through the Message Batches API
 *       ({@link BatchingAiProvider}): the same request, answered later at about half the price. The
 *       refusal fallback isn't requested there; a refused batch answer fails, and the stage asks live.</li>
 * </ul>
 */
@Component
public class AnthropicProvider implements BatchingAiProvider {

    /** Thinking counts toward max_tokens, so small limits would cut answers off. */
    static final long MIN_MAX_TOKENS = 16_000;
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    private final String apiKey;
    private final String baseUrl;
    private final boolean refusalFallback;
    private volatile AnthropicClient client;

    @Autowired
    public AnthropicProvider(@Value("${cmo2.ai.api-key:}") String apiKey,
                             @Value("${cmo2.ai.anthropic.refusal-fallback:true}") boolean refusalFallback) {
        this(apiKey, null, refusalFallback);
    }

    AnthropicProvider(String apiKey, String baseUrl, boolean refusalFallback) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.refusalFallback = refusalFallback;
    }

    @Override
    public String name() {
        return "anthropic";
    }

    @Override
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public AiResult generate(AiRequest request, String modelId) {
        return toResult(client().messages().create(params(request, modelId)));
    }

    /** The answer's text and usage; a refusal is an error, not empty text. */
    static AiResult toResult(Message message) {
        if (message.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
            String category = message.stopDetails().flatMap(d -> d.category()).map(Object::toString).orElse("unspecified");
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Claude declined this request (" + category + ")");
        }

        String text = message.content().stream()
                .flatMap(block -> block.text().stream())
                .map(t -> t.text())
                .collect(Collectors.joining("\n"));

        long inTokens = message.usage().inputTokens();
        long outTokens = message.usage().outputTokens();
        long cacheRead = message.usage().cacheReadInputTokens().orElse(0L);
        long cacheWrite = message.usage().cacheCreationInputTokens().orElse(0L);
        return new AiResult(text, inTokens, outTokens, message.model().toString(), cacheRead, cacheWrite);
    }

    MessageCreateParams params(AiRequest request, String modelId) {
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                .model(modelId)
                .maxTokens(Math.max(MIN_MAX_TOKENS, request.maxTokens()))
                .outputConfig(outputConfig(request));
        if (request.cacheBreaks().isEmpty()) {
            builder.addUserMessage(request.userPrompt());
        } else {
            builder.addUserMessageOfBlockParams(userBlocks(request));
        }
        List<TextBlockParam> system = systemBlocks(request);
        if (!system.isEmpty()) {
            builder.systemOfTextBlockParams(system);
        }
        if (refusalFallback) {
            // SDK 2.34 has no typed field for this beta; the API takes it as a body property plus header.
            builder.putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }
        return builder.build();
    }

    /** The same request as {@link #params}, for the Message Batches API (without the refusal fallback). */
    BatchCreateParams.Request.Params batchParams(AiRequest request, String modelId) {
        BatchCreateParams.Request.Params.Builder builder = BatchCreateParams.Request.Params.builder()
                .model(modelId)
                .maxTokens(Math.max(MIN_MAX_TOKENS, request.maxTokens()))
                .outputConfig(outputConfig(request));
        if (request.cacheBreaks().isEmpty()) {
            builder.addUserMessage(request.userPrompt());
        } else {
            builder.addUserMessageOfBlockParams(userBlocks(request));
        }
        List<TextBlockParam> system = systemBlocks(request);
        if (!system.isEmpty()) {
            builder.systemOfTextBlockParams(system);
        }
        return builder.build();
    }

    @Override
    public String submitBatch(String customId, AiRequest request, String modelId) {
        MessageBatch batch = client().messages().batches().create(BatchCreateParams.builder()
                .addRequest(BatchCreateParams.Request.builder().customId(customId).params(batchParams(request, modelId)).build())
                .build());
        return batch.id();
    }

    @Override
    public BatchPoll pollBatch(String batchId, String customId) {
        MessageBatch batch = client().messages().batches().retrieve(batchId);
        if (!MessageBatch.ProcessingStatus.ENDED.equals(batch.processingStatus())) {
            return BatchPoll.pending();
        }
        try (StreamResponse<MessageBatchIndividualResponse> results = client().messages().batches().resultsStreaming(batchId)) {
            MessageBatchIndividualResponse mine = results.stream()
                    .filter(r -> customId.equals(r.customId())).findFirst().orElse(null);
            if (mine == null) return BatchPoll.failed("The batch ended without an answer for this request");
            MessageBatchResult result = mine.result();
            if (result.isSucceeded()) {
                try {
                    return BatchPoll.succeeded(toResult(result.asSucceeded().message()));
                } catch (ApiException e) {
                    return BatchPoll.failed(e.getMessage());
                }
            }
            if (result.isErrored()) return BatchPoll.failed("Claude returned an error: " + result.asErrored().error().error());
            if (result.isExpired()) return BatchPoll.failed("The batch expired before it was answered");
            return BatchPoll.failed("The batch was canceled");
        }
    }

    private static OutputConfig outputConfig(AiRequest request) {
        OutputConfig.Builder output = OutputConfig.builder().effort(effort(request.tier()));
        if (request.jsonSchema() != null) {
            Map<String, JsonValue> schema = new LinkedHashMap<>();
            JsonSchemas.forProvider(request.jsonSchema()).forEach((k, v) -> schema.put(k, JsonValue.from(v)));
            output.format(JsonOutputFormat.builder()
                    .schema(JsonOutputFormat.Schema.builder().putAllAdditionalProperties(schema).build())
                    .build());
        }
        return output.build();
    }

    /** The customer context first, marked for caching, then the task's own system prompt. */
    private static List<TextBlockParam> systemBlocks(AiRequest request) {
        List<TextBlockParam> system = new ArrayList<>();
        if (request.context() != null && !request.context().isBlank()) {
            system.add(TextBlockParam.builder().text(request.context())
                    .cacheControl(CacheControlEphemeral.builder().build()).build());
        }
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            system.add(TextBlockParam.builder().text(request.systemPrompt()).build());
        }
        return system;
    }

    /**
     * The user prompt as text blocks cut at its cache breaks, the block ending at the last break marked
     * for caching. The blocks together are exactly the prompt. Calls that send the same leading blocks
     * again (the next Avatar Lab section, the next Content Studio draft) read them from the cache; the
     * API also finds a shorter prefix cached by an earlier call at any earlier block boundary.
     */
    static List<ContentBlockParam> userBlocks(AiRequest request) {
        List<String> parts = request.userBlocks();
        int cached = request.cacheBreaks().size() - 1;
        List<ContentBlockParam> blocks = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            TextBlockParam.Builder block = TextBlockParam.builder().text(parts.get(i));
            if (i == cached) {
                block.cacheControl(CacheControlEphemeral.builder().build());
            }
            blocks.add(ContentBlockParam.ofText(block.build()));
        }
        return blocks;
    }

    static OutputConfig.Effort effort(AiModelTier tier) {
        return switch (tier) {
            case STRATEGY -> OutputConfig.Effort.HIGH;
            case GENERATION -> OutputConfig.Effort.MEDIUM;
            case TRANSCRIPTION -> OutputConfig.Effort.LOW; // never routed here; Claude can't take audio
            case TRANSLATION -> OutputConfig.Effort.LOW;
        };
    }

    private AnthropicClient client() {
        AnthropicClient local = client;
        if (local == null) {
            synchronized (this) {
                local = client;
                if (local == null) {
                    if (!isConfigured()) {
                        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                                "AI provider 'anthropic' selected but cmo2.ai.api-key is not set");
                    }
                    AnthropicOkHttpClient.Builder b = AnthropicOkHttpClient.builder().apiKey(apiKey);
                    if (baseUrl != null) b.baseUrl(baseUrl);
                    local = b.build();
                    client = local;
                }
            }
        }
        return local;
    }
}
