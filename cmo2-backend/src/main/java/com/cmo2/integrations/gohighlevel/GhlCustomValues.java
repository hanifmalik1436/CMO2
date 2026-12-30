package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CreateCustomValue;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListCustomValues;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.UpdateCustomValue;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A customer's GHL custom values (the {@code {{custom_values.*}}} their Snapshot workflows, emails and
 * pages read). Listing is read-only; changing one goes through {@link GhlActionExecutor}, so it is
 * checked against its risk tier and audited.
 */
@Service
public class GhlCustomValues {

    static final int MAX_VALUE_PREVIEW = 300;

    private final GhlActionExecutor executor;
    private final PlatformConnectionRepository connections;
    private final ConnectionService connectionService;
    private final GoHighLevelConnector ghl;

    public GhlCustomValues(GhlActionExecutor executor, PlatformConnectionRepository connections,
                           ConnectionService connectionService, GoHighLevelConnector ghl) {
        this.executor = executor;
        this.connections = connections;
        this.connectionService = connectionService;
        this.ghl = ghl;
    }

    /** {@code value} is shortened for prompts; the full text is never needed to choose one. */
    public record CustomValue(String id, String name, String value) {}

    /** The customer's custom values, or none when it has no live GHL sub-account (e.g. demo). */
    public List<CustomValue> list(Long companyId) {
        if (!isLive(companyId)) {
            return List.of();
        }
        JsonNode body = executor.execute(companyId, new ListCustomValues(), Actor.AGENT, null);
        JsonNode values = body == null ? null : body.path("customValues");
        List<CustomValue> out = new ArrayList<>();
        if (values == null || !values.isArray()) return out;
        for (JsonNode v : values) {
            String id = v.path("id").asText("");
            if (id.isBlank()) continue;
            String value = v.path("value").asText("");
            out.add(new CustomValue(id, v.path("name").asText(null),
                    value.length() <= MAX_VALUE_PREVIEW ? value : value.substring(0, MAX_VALUE_PREVIEW) + "…"));
        }
        return out;
    }

    /**
     * A custom value in full, with the {@code fieldKey} GHL merges it by (e.g.
     * {@code {{ custom_values.cmo2_sms_1 }}}); null when GHL didn't send one.
     */
    public record Slot(String id, String name, String fieldKey, String value) {}

    /** Every custom value of the customer's live sub-account, with full values (the caller checks it is live). */
    public List<Slot> slots(Long companyId, Actor actor) {
        JsonNode body = executor.execute(companyId, new ListCustomValues(), actor, null);
        JsonNode values = body == null ? null : body.path("customValues");
        List<Slot> out = new ArrayList<>();
        if (values == null || !values.isArray()) return out;
        for (JsonNode v : values) {
            String id = v.path("id").asText("");
            if (id.isBlank()) continue;
            String key = v.path("fieldKey").asText("");
            out.add(new Slot(id, v.path("name").asText(""), key.isBlank() ? null : key, v.path("value").asText("")));
        }
        return out;
    }

    /** Creates a custom value and returns it as GHL saved it (its id and fieldKey when GHL sends them). */
    public Slot create(Long companyId, String name, String value, Actor actor, String approvalRef) {
        CreateCustomValue action;
        try {
            action = new CreateCustomValue(name, value);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        JsonNode body = executor.execute(companyId, action, actor, approvalRef);
        JsonNode v = body == null ? null : body.path("customValue");
        if (v == null || v.isMissingNode() || !v.isObject()) v = body;
        String id = v == null ? "" : v.path("id").asText("");
        String key = v == null ? "" : v.path("fieldKey").asText("");
        return new Slot(id.isBlank() ? null : id, action.name(), key.isBlank() ? null : key, value);
    }

    /**
     * Replaces one custom value's text; {@code approvalRef} names what approved it (e.g. "experiment:12").
     * GHL's PUT needs the value's name as well (it answers 422 "name should not be empty" without it), so
     * this looks the current name up first.
     */
    public void update(Long companyId, String customValueId, String value, Actor actor, String approvalRef) {
        String name = slots(companyId, actor).stream()
                .filter(s -> s.id().equals(customValueId))
                .map(Slot::name)
                .filter(n -> n != null && !n.isBlank())
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("GHL has no custom value " + customValueId + " any more"));
        update(companyId, customValueId, name, value, actor, approvalRef);
    }

    /** Replaces one custom value's text, keeping {@code name} (GHL requires it on every update). */
    public void update(Long companyId, String customValueId, String name, String value, Actor actor, String approvalRef) {
        if (name == null || name.isBlank()) throw ApiException.badRequest("A custom value update needs its name");
        UpdateCustomValue action;
        try {
            action = new UpdateCustomValue(customValueId, name, value);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        executor.execute(companyId, action, actor, approvalRef);
    }

    private boolean isLive(Long companyId) {
        Optional<PlatformConnection> conn = connections.findFirstByCompanyIdAndPlatform(companyId, Platform.GOHIGHLEVEL);
        if (conn.isEmpty()) return false;
        try {
            return ghl.isLive(connectionService.credentials(conn.get()));
        } catch (RuntimeException e) {
            return false;
        }
    }
}
