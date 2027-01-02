package com.cmo2.avatars.os;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.ai.PromptRegistry.StrategistTurn;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Writes an Avatar OS step in the background (one AI call, which can take a minute or two), on the
 * Avatar Lab's executor. A failed run keeps its inputs and can be tried again.
 */
@Component
public class AvatarOsRunner {

    private static final Logger log = LoggerFactory.getLogger(AvatarOsRunner.class);
    static final String TRY_AGAIN = "Something went wrong writing this step. Click Try again.";
    static final String INTERRUPTED = "CMO² restarted before this step finished. Click Try again.";

    private final AvatarOsWorkRepository works;
    private final AvatarOsInputs inputs;
    private final AvatarOsChats chats;
    private final AiService ai;
    private final PromptRegistry prompts;
    private final CustomerIdentityService identity;
    private final TaskExecutor executor;
    private final Instant processStart = Instant.now();

    public AvatarOsRunner(AvatarOsWorkRepository works, AvatarOsInputs inputs, AvatarOsChats chats, AiService ai,
                          PromptRegistry prompts, CustomerIdentityService identity,
                          @Qualifier("avatarTaskExecutor") TaskExecutor executor) {
        this.works = works;
        this.inputs = inputs;
        this.chats = chats;
        this.ai = ai;
        this.prompts = prompts;
        this.identity = identity;
        this.executor = executor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void failInterrupted() {
        int n = works.failInterrupted(processStart, INTERRUPTED);
        if (n > 0) log.info("{} Avatar OS runs were interrupted by a restart", n);
    }

    /** Internal: the run must already be saved as RUNNING. */
    public void submit(Long tenantId, Long workId) {
        try {
            executor.execute(() -> run(tenantId, workId));
        } catch (TaskRejectedException e) {
            find(tenantId, workId).ifPresent(w -> fail(w, "Too many runs are waiting. Click Try again in a few minutes."));
        }
    }

    void run(Long tenantId, Long workId) {
        TenantContext.set(tenantId, null);
        try {
            AvatarOsWork work = find(tenantId, workId).orElse(null);
            if (work == null) return;
            try (AiCallScope scope = AiCallScope.forCompany(work.getCompanyId())) {
                String step = work.getStep().name();
                AvatarOsChats.Conversation conversation = work.getStep() == AvatarOsStep.STORY_MINER
                        ? chats.conversation(tenantId, workId) : new AvatarOsChats.Conversation(List.<StrategistTurn>of(), 0);
                AvatarOsOutput output = AvatarOsOutput.fromAnswer(
                        ai.generateJson(prompts.forAvatarOs(step, inputs.identityBlock(work),
                                inputs.data(work), conversation.turns(), conversation.omitted(), inputs.notes(work)),
                                PromptRegistry.avatarOsSchema(step)),
                        PromptRegistry.avatarOsSections(step), PromptRegistry.avatarOsMaxItems(step));
                if (output.sections().isEmpty() && output.items().isEmpty()) {
                    throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "The AI's answer had no sections. Click Try again.");
                }
                work.setOutputJson(output.toJson());
                work.setStatus(AvatarOsWork.READY);
                work.setNote(null);
                works.save(work);
            } catch (ApiException e) {
                log.warn("Avatar OS run {} failed: {}", workId, e.getMessage());
                fail(work, e.getMessage());
            } catch (Exception e) {
                log.error("Avatar OS run {} failed", workId, e);
                fail(work, TRY_AGAIN);
            }
        } finally {
            TenantContext.clear();
        }
    }

    private Optional<AvatarOsWork> find(Long tenantId, Long workId) {
        return works.findById(workId).filter(w -> tenantId.equals(w.getTenantId()));
    }

    private void fail(AvatarOsWork work, String note) {
        work.setStatus(AvatarOsWork.FAILED);
        work.setNote(note == null || note.length() <= 500 ? note : note.substring(0, 500));
        works.save(work);
    }
}
