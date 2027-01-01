package com.cmo2.strategists.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.ai.PromptRegistry.StrategistTurn;
import com.cmo2.ai.AiService;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.strategists.domain.MessageRole;
import com.cmo2.strategists.domain.SessionStatus;
import com.cmo2.strategists.domain.StrategistAgent;
import com.cmo2.strategists.domain.StrategistMessage;
import com.cmo2.strategists.domain.StrategistSession;
import com.cmo2.strategists.dto.StrategistDtos.MessageResponse;
import com.cmo2.strategists.dto.StrategistDtos.SessionDetailResponse;
import com.cmo2.strategists.dto.StrategistDtos.SessionResponse;
import com.cmo2.strategists.repository.StrategistMessageRepository;
import com.cmo2.strategists.repository.StrategistSessionRepository;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The strategist session engine: assemble company context, hold a conversation with
 * the agent (each turn metered through {@link AiService}), and produce the agent's
 * structured deliverables. All AI calls go through the budgeted AiService.
 */
@Service
public class SessionService {

    private final StrategistSessionRepository sessionRepo;
    private final StrategistMessageRepository messageRepo;
    private final CompanyRepository companyRepo;
    private final AgentRegistry agents;
    private final AiService aiService;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final CustomerIdentityService identity;
    private final PromptRegistry prompts;

    /** The conversation each call carries: at most this many earlier messages … */
    static final int HISTORY_MESSAGES = 30;
    /** … and at most this many characters of them (newest kept). */
    static final int HISTORY_CHARS = 40_000;

    public SessionService(StrategistSessionRepository sessionRepo, StrategistMessageRepository messageRepo,
                          CompanyRepository companyRepo, AgentRegistry agents, AiService aiService,
                          AuditService audit, ObjectMapper objectMapper, CustomerIdentityService identity,
                          PromptRegistry prompts) {
        this.sessionRepo = sessionRepo;
        this.messageRepo = messageRepo;
        this.companyRepo = companyRepo;
        this.agents = agents;
        this.aiService = aiService;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.identity = identity;
        this.prompts = prompts;
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public SessionResponse start(Long companyId, String agentCode, String avatarPersona) {
        Company company = TenantGuard.owned(companyRepo.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
        StrategistAgent agent = agents.requireByCode(agentCode);

        StrategistSession session = new StrategistSession();
        session.setCompanyId(companyId);
        session.setAgentCode(agentCode);
        session.setStatus(SessionStatus.ACTIVE);
        session.setContextJson(buildContext(company, avatarPersona));
        session = sessionRepo.save(session);

        saveMessage(session.getId(), MessageRole.SYSTEM, agent.getSystemPrompt(), 0);
        audit.record("STRATEGIST_SESSION_STARTED", "StrategistSession",
                String.valueOf(session.getId()), agent.getName() + " for company " + companyId);
        return SessionResponse.of(session, agent.getName(), 0);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public MessageResponse sendMessage(Long sessionId, String content) {
        StrategistSession session = ownedSession(sessionId);
        StrategistAgent agent = agents.requireByCode(session.getAgentCode());

        // The conversation before this message: the strategist answers in its light.
        Conversation history = conversation(sessionId);
        saveMessage(sessionId, MessageRole.USER, content, 0);

        AiResult result;
        try (AiCallScope scope = AiCallScope.forCompany(session.getCompanyId())) {
            result = aiService.generate(prompts.forStrategistChat(agent.getCode(), agent.getSystemPrompt(),
                    companyFacts(session), identity.identityBlock(session.getTenantId(), session.getCompanyId()),
                    identity.figuresBlock(session.getTenantId(), session.getCompanyId()),
                    history.turns(), history.omitted(), content));
        }

        StrategistMessage assistant = saveMessage(sessionId, MessageRole.ASSISTANT, result.text(),
                (int) Math.min(Integer.MAX_VALUE, result.totalTokens()));
        return MessageResponse.of(assistant);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public SessionResponse produceDeliverables(Long sessionId) {
        StrategistSession session = ownedSession(sessionId);
        StrategistAgent agent = agents.requireByCode(session.getAgentCode());

        List<String> names = agents.deliverables(agent);
        Conversation history = conversation(sessionId);
        JsonNode answer;
        try (AiCallScope scope = AiCallScope.forCompany(session.getCompanyId())) {
            answer = aiService.generateJson(prompts.forStrategistDeliverables(agent.getCode(), agent.getSystemPrompt(),
                    names, companyFacts(session), identity.identityBlock(session.getTenantId(), session.getCompanyId()),
                    identity.figuresBlock(session.getTenantId(), session.getCompanyId()),
                    history.turns(), history.omitted()), PromptRegistry.strategistDeliverablesSchema(names));
        }
        StrategistDeliverables deliverables = StrategistDeliverables.fromAnswer(answer, names);
        if (deliverables.sections().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The AI returned no deliverables; try again");
        }

        // Back to COMPLETED even if an earlier set was approved: the new set waits for the phase's gate.
        session.setDeliverablesJson(deliverables.toJson());
        session.setStatus(SessionStatus.COMPLETED);
        sessionRepo.save(session);

        audit.record("STRATEGIST_DELIVERABLES", "StrategistSession", String.valueOf(sessionId),
                agent.getName() + ": " + deliverables.sections().size() + " deliverable(s)");
        return SessionResponse.of(session, agent.getName(), countMessages(sessionId));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST','VIEWER')")
    public List<SessionResponse> list(Long companyId) {
        TenantGuard.owned(companyRepo.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
        return sessionRepo.findByCompanyIdOrderByCreatedAtDesc(companyId).stream()
                .map(s -> SessionResponse.of(s, agentName(s.getAgentCode()), countMessages(s.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST','VIEWER')")
    public SessionDetailResponse get(Long sessionId) {
        StrategistSession session = ownedSession(sessionId);
        List<MessageResponse> messages = messageRepo.findBySessionIdOrderByCreatedAtAsc(sessionId).stream()
                .map(MessageResponse::of)
                .toList();
        long chat = messages.stream().filter(m -> !MessageRole.SYSTEM.name().equals(m.role())).count();
        return new SessionDetailResponse(SessionResponse.of(session, agentName(session.getAgentCode()), (int) chat), messages);
    }

    // ---- helpers -------------------------------------------------------------

    private StrategistSession ownedSession(Long sessionId) {
        return TenantGuard.owned(sessionRepo.findById(sessionId))
                .orElseThrow(() -> ApiException.notFound("Session not found"));
    }

    private StrategistMessage saveMessage(Long sessionId, MessageRole role, String content, int tokens) {
        StrategistMessage m = new StrategistMessage();
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setTokensUsed(tokens);
        return messageRepo.save(m);
    }

    /** The earlier messages a call carries, oldest first, and how many older ones were left out. */
    record Conversation(List<StrategistTurn> turns, int omitted) {}

    /** The last {@link #HISTORY_MESSAGES} owner and strategist messages, within {@link #HISTORY_CHARS} characters. */
    Conversation conversation(Long sessionId) {
        List<StrategistMessage> all = messageRepo.findBySessionIdOrderByIdAsc(sessionId).stream()
                .filter(m -> m.getRole() != MessageRole.SYSTEM && m.getContent() != null && !m.getContent().isBlank())
                .toList();
        List<StrategistTurn> kept = new ArrayList<>();
        int chars = 0;
        for (int i = all.size() - 1; i >= 0 && kept.size() < HISTORY_MESSAGES; i--) {
            String text = all.get(i).getContent();
            if (chars + text.length() > HISTORY_CHARS && !kept.isEmpty()) break;
            chars += text.length();
            kept.add(0, new StrategistTurn(all.get(i).getRole() == MessageRole.USER, text));
        }
        return new Conversation(kept, all.size() - kept.size());
    }

    private int countMessages(Long sessionId) {
        return (int) messageRepo.countBySessionIdAndRoleNot(sessionId, MessageRole.SYSTEM);
    }

    /** The customer's facts saved when the session started, one per line (single lines: data, not instructions). */
    private String companyFacts(StrategistSession session) {
        if (session.getContextJson() == null || session.getContextJson().isBlank()) return "";
        try {
            JsonNode ctx = objectMapper.readTree(session.getContextJson());
            StringBuilder sb = new StringBuilder();
            JsonNode co = ctx.path("company");
            line(sb, "Name", co.path("name").asText(null));
            line(sb, "Industry", co.path("industry").asText(null));
            line(sb, "Brand voice", co.path("brandVoice").asText(null));
            line(sb, "Website", co.path("website").asText(null));
            line(sb, "Audience persona", ctx.path("avatarPersona").asText(null));
            return sb.toString().strip();
        } catch (Exception e) {
            return "";
        }
    }

    private static void line(StringBuilder sb, String label, String value) {
        if (value == null || value.isBlank() || "null".equals(value)) return;
        sb.append(label).append(": ").append(value.replaceAll("\\s+", " ").strip()).append('\n');
    }

    private String buildContext(Company company, String avatarPersona) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        Map<String, Object> co = new LinkedHashMap<>();
        co.put("name", company.getName());
        co.put("industry", company.getIndustry());
        co.put("brandVoice", company.getBrandVoice());
        co.put("website", company.getWebsite());
        ctx.put("company", co);
        if (avatarPersona != null && !avatarPersona.isBlank()) {
            ctx.put("avatarPersona", avatarPersona.trim());
        }
        try {
            return objectMapper.writeValueAsString(ctx);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String agentName(String code) {
        try {
            return agents.requireByCode(code).getName();
        } catch (Exception e) {
            return code;
        }
    }
}
