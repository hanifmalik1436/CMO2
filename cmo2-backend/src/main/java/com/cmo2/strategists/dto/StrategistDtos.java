package com.cmo2.strategists.dto;

import com.cmo2.strategists.domain.ReviewGate;
import com.cmo2.strategists.domain.StrategistMessage;
import com.cmo2.strategists.domain.StrategistSession;
import com.cmo2.strategists.service.StrategistDeliverables;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Request/response DTOs for the AI Strategist Council. */
public final class StrategistDtos {

    private StrategistDtos() {}

    public record AgentResponse(String code, String name, int phase, List<String> deliverables) {}

    public record StartSessionRequest(
            @NotBlank String agentCode,
            @Size(max = 4000) String avatarPersona
    ) {}

    public record MessageRequest(@NotBlank @Size(max = 8000) String content) {}

    public record MessageResponse(Long id, String role, String content, int tokensUsed, Instant createdAt) {
        public static MessageResponse of(StrategistMessage m) {
            return new MessageResponse(m.getId(), m.getRole().name(), m.getContent(), m.getTokensUsed(), m.getCreatedAt());
        }
    }

    /**
     * @param deliverablesJson {"summary", "deliverables": [{"title", "body"}]}, or free text from sessions before
     *                         the structured format
     */
    public record SessionResponse(
            Long id, Long companyId, String agentCode, String agentName,
            String status, String deliverablesJson, Instant createdAt,
            Instant updatedAt, int messageCount, int deliverableCount
    ) {
        public static SessionResponse of(StrategistSession s, String agentName, int messageCount) {
            return new SessionResponse(s.getId(), s.getCompanyId(), s.getAgentCode(), agentName,
                    s.getStatus().name(), s.getDeliverablesJson(), s.getCreatedAt(), s.getUpdatedAt(), messageCount,
                    StrategistDeliverables.parse(s.getDeliverablesJson()).sections().size());
        }
    }

    public record SessionDetailResponse(SessionResponse session, List<MessageResponse> messages) {}

    /** @param waiting this phase's sessions with deliverables not approved yet; approving again releases them */
    public record GateResponse(String gateCode, int phase, String status, Long approvedBy, Instant approvedAt, String notes,
                               int waiting) {
        public static GateResponse of(ReviewGate g, int waiting) {
            return new GateResponse(g.getGateCode(), g.getPhase(), g.getStatus().name(),
                    g.getApprovedBy(), g.getApprovedAt(), g.getNotes(), waiting);
        }
    }

    public record ApproveGateRequest(@Size(max = 1000) String notes) {}
}
