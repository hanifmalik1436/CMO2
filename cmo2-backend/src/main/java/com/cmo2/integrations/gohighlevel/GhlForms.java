package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListForms;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** The forms in a customer's GHL sub-account, read through {@link GhlActionExecutor}. */
@Service
public class GhlForms {

    /** At most this many pages are read (500 forms). */
    static final int MAX_PAGES = 10;

    private final GhlActionExecutor executor;

    public GhlForms(GhlActionExecutor executor) {
        this.executor = executor;
    }

    /** A form: GHL's id and its name. */
    public record Form(String id, String name) {}

    public List<Form> forms(Long companyId) {
        List<Form> out = new ArrayList<>();
        for (int i = 0; i < MAX_PAGES; i++) {
            JsonNode body = executor.execute(companyId, new ListForms(i * GhlAction.FORM_PAGE), Actor.HUMAN, null);
            JsonNode list = body == null ? null : body.path("forms");
            int size = list != null && list.isArray() ? list.size() : 0;
            for (int k = 0; k < size; k++) {
                JsonNode f = list.get(k);
                String id = f.path("id").asText(f.path("_id").asText(""));
                String name = f.path("name").asText("").strip();
                if (!id.isBlank()) out.add(new Form(id, name.isBlank() ? id : name));
            }
            if (size < GhlAction.FORM_PAGE) break;
        }
        return out;
    }
}
