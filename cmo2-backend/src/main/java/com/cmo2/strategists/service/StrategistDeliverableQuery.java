package com.cmo2.strategists.service;

import com.cmo2.strategists.domain.SessionStatus;
import com.cmo2.strategists.domain.StrategistAgent;
import com.cmo2.strategists.domain.StrategistSession;
import com.cmo2.strategists.repository.StrategistSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class StrategistDeliverableQuery implements StrategistDeliverableProvider {

    private final StrategistSessionRepository sessionRepo;
    private final AgentRegistry agents;

    public StrategistDeliverableQuery(StrategistSessionRepository sessionRepo, AgentRegistry agents) {
        this.sessionRepo = sessionRepo;
        this.agents = agents;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ApprovedStrategy> approved(Long tenantId, Long companyId) {
        // The newest approved session per agent; an approved session isn't saved again, so updatedAt is when it was approved.
        Map<String, StrategistSession> newest = new LinkedHashMap<>();
        for (StrategistSession s : sessionRepo.findByTenantIdAndCompanyIdAndStatus(tenantId, companyId, SessionStatus.APPROVED)) {
            StrategistSession seen = newest.get(s.getAgentCode());
            if (seen == null || approvedAt(s).isAfter(approvedAt(seen))) newest.put(s.getAgentCode(), s);
        }
        List<ApprovedStrategy> out = new ArrayList<>();
        Map<String, Integer> ranks = new LinkedHashMap<>();
        for (StrategistSession s : newest.values()) {
            StrategistDeliverables d = StrategistDeliverables.parse(s.getDeliverablesJson());
            if (d.isEmpty()) continue;
            String name = s.getAgentCode();
            int phase = 9;
            int order = 99;
            try {
                StrategistAgent agent = agents.requireByCode(s.getAgentCode());
                name = agent.getName();
                phase = agent.getPhase();
                order = agent.getSortOrder();
            } catch (RuntimeException ignored) {
                // An agent removed from the council: keep its deliverables under its code.
            }
            out.add(new ApprovedStrategy(s.getAgentCode(), name, phase, approvedAt(s), d));
            ranks.put(s.getAgentCode(), order);
        }
        out.sort(Comparator.comparingInt(ApprovedStrategy::phase).thenComparingInt(a -> ranks.getOrDefault(a.agentCode(), 99)));
        return out;
    }

    private static Instant approvedAt(StrategistSession s) {
        Instant at = s.getUpdatedAt() != null ? s.getUpdatedAt() : s.getCreatedAt();
        return at == null ? Instant.EPOCH : at;
    }
}
