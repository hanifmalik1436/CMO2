package com.cmo2.avatars.os;

import com.cmo2.ai.PromptRegistry.StrategistTurn;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The conversation of an Avatar OS chat step, as the AI is shown it: the newest turns that fit. */
@Component
public class AvatarOsChats {

    static final int HISTORY_MESSAGES = 30;
    static final int HISTORY_CHARS = 40_000;

    public record Conversation(List<StrategistTurn> turns, int omitted) {}

    private final AvatarOsMessageRepository messages;

    public AvatarOsChats(AvatarOsMessageRepository messages) {
        this.messages = messages;
    }

    /** Internal: names the tenant, so it works on background threads too. */
    public Conversation conversation(Long tenantId, Long workId) {
        List<AvatarOsMessage> all = messages.findByTenantIdAndWorkIdOrderByIdAsc(tenantId, workId);
        List<StrategistTurn> kept = new ArrayList<>();
        int chars = 0;
        for (int i = all.size() - 1; i >= 0 && kept.size() < HISTORY_MESSAGES; i--) {
            String text = all.get(i).getContent() == null ? "" : all.get(i).getContent();
            if (!kept.isEmpty() && chars + text.length() > HISTORY_CHARS) break;
            chars += text.length();
            kept.add(new StrategistTurn(AvatarOsMessage.USER.equals(all.get(i).getRole()), text));
        }
        Collections.reverse(kept);
        return new Conversation(kept, all.size() - kept.size());
    }
}
