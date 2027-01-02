package com.cmo2.assets;

import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.dto.AssetDtos.SmsPushRequest;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.sms.SmsPublisher;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlCustomValues;
import com.cmo2.integrations.gohighlevel.GhlCustomValues.Slot;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlForms;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.manychat.ManyChatClient;
import com.cmo2.integrations.manychat.ManyChatClient.BotField;
import com.cmo2.integrations.manychat.ManyChatClient.ManyChatException;
import com.cmo2.integrations.manychat.ManyChatClient.PageInfo;
import com.cmo2.integrations.manychat.ManyChatConnectionRepository;
import com.cmo2.integrations.manychat.ManyChatService;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SMS campaigns through the real API: approved texts go into fixed GHL custom values that one GHL
 * workflow sends, a push over a campaign still mid-drip needs confirming, and the texts can also go
 * into the customer's ManyChat bot fields. GHL and ManyChat are mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SmsFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    SmsPublisher sms;
    @Autowired
    ManyChatService manyChatService;
    @Autowired
    ManyChatConnectionRepository manyChatConnections;
    @Autowired
    Published published;

    @MockBean
    GhlCustomValues values;
    @MockBean
    GhlVoice ghlVoice;
    @MockBean
    GhlEmail ghlEmail;
    @MockBean
    ManyChatClient manyChat;
    @MockBean
    GhlForms ghlForms;
    @SpyBean
    GoHighLevelConnector ghl;

    @TestConfiguration
    static class Events {
        @Bean
        Published smsPublished() {
            return new Published();
        }
    }

    static class Published {
        final Queue<AssetPublishedEvent> events = new ConcurrentLinkedQueue<>();

        @EventListener
        void on(AssetPublishedEvent e) {
            events.add(e);
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    // ------------------------------------------------------------------ helpers

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "sms." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Fitness"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long draft(String token, long company) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "SMS_CAMPAIGN", "brief", "Welcome texts for new leads"))).get("english").get("id").asLong();
    }

    private long approved(String token, long company, String body) throws Exception {
        long id = draft(token, company);
        if (body != null) ok(call(token, HttpMethod.PUT, "/api/assets/" + id + "/content", Map.of("body", body)));
        ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/approve", null));
        return id;
    }

    private ResultActions call(String token, HttpMethod method, String path, Object body) throws Exception {
        var req = MockMvcRequestBuilders.request(method, path);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode ok(ResultActions result) throws Exception {
        String body = result.andExpect(r -> assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString())
                .isBetween(200, 299)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isEmpty() ? null : json.readTree(body);
    }

    /** A live sub-account whose custom values behave like GHL's: created ones are listed, updates replace the value. */
    private Map<String, Slot> live(long company) {
        doReturn(true).when(ghl).isLive(any());
        when(ghlVoice.smsNumbers(company)).thenReturn(List.of(new Option("+15550001", "+15550001 (Main line)")));
        Map<String, Slot> store = new LinkedHashMap<>();
        AtomicInteger n = new AtomicInteger();
        when(values.slots(company, Actor.HUMAN)).thenAnswer(i -> new ArrayList<>(store.values()));
        when(values.create(eq(company), anyString(), anyString(), eq(Actor.HUMAN), anyString())).thenAnswer(i -> {
            String name = i.getArgument(1);
            String key = name.toLowerCase().replace(' ', '_');
            Slot s = new Slot("cv" + n.incrementAndGet(), name, "{{ custom_values." + key + " }}", i.getArgument(2));
            store.put(s.id(), s);
            return s;
        });
        doAnswer(i -> {
            Slot old = store.get(i.<String>getArgument(1));
            assertThat(i.<String>getArgument(2)).isEqualTo(old.name()); // GHL refuses an update without the name
            store.put(old.id(), new Slot(old.id(), old.name(), old.fieldKey(), i.getArgument(3)));
            return null;
        }).when(values).update(eq(company), anyString(), anyString(), anyString(), eq(Actor.HUMAN), anyString());
        return store;
    }

    private static String slotValue(Map<String, Slot> store, String name) {
        return store.values().stream().filter(s -> s.name().equals(name)).map(Slot::value).findFirst().orElse(null);
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void approvedTextsGoIntoGhlSlotsThatOneWorkflowSends() throws Exception {
        String token = register();
        long company = company(token);
        Map<String, Slot> store = live(company);
        long id = approved(token, company, null);
        String a = "/api/assets/" + id + "/sms/";
        String ref = "asset:" + id;

        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isTrue();
        assertThat(options.get("problem").isNull()).isTrue();
        assertThat(options.get("campaign").asText()).isEqualTo("New client welcome");
        assertThat(options.get("texts")).hasSize(4);
        assertThat(options.get("texts").get(0).get("ghlText").asText()).startsWith("Hi {{contact.first_name}},").contains("Reply STOP");
        assertThat(options.get("texts").get(0).get("segments").asInt()).isEqualTo(1);
        assertThat(options.get("smsNumbers").get(0).asText()).isEqualTo("+15550001 (Main line)");
        assertThat(options.get("holder").isNull()).isTrue();
        assertThat(options.get("recipe").toString()).contains("Contact Tag added, tag \\\"cmo2-sms\\\"", "Wait 2 days");
        assertThat(options.get("manyChat").get("connected").asBoolean()).isFalse();

        JsonNode first = ok(call(token, HttpMethod.POST, a + "push", Map.of("confirmOverwrite", false)));
        assertThat(first.get("deployment").get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(first.get("deployment").get("scheduledCount").asInt()).isEqualTo(4);
        assertThat(first.get("deployment").get("settings").get("slots")).hasSize(5);
        assertThat(first.get("notes")).isEmpty();
        ArgumentCaptor<String> names = ArgumentCaptor.forClass(String.class);
        verify(values, times(5)).create(eq(company), names.capture(), anyString(), eq(Actor.HUMAN), eq(ref));
        assertThat(names.getAllValues()).containsExactly("CMO2 SMS 1", "CMO2 SMS 2", "CMO2 SMS 3", "CMO2 SMS 4", "CMO2 SMS campaign");
        assertThat(slotValue(store, "CMO2 SMS 1")).startsWith("Hi {{contact.first_name}},");
        assertThat(slotValue(store, "CMO2 SMS campaign")).startsWith("New client welcome · asset " + id + " · pushed ");
        assertThat(assets.findById(id).orElseThrow().getStatus()).isEqualTo(AssetStatus.DEPLOYED);
        assertThat(published.events).anyMatch(e -> e.assetId().equals(id));

        // Pushing again updates the same slots: nothing is created twice, unchanged texts aren't rewritten.
        ok(call(token, HttpMethod.POST, a + "push", null));
        verify(values, times(5)).create(anyLong(), anyString(), anyString(), any(), anyString());
        verify(values, never()).update(eq(company), eq("cv1"), anyString(), anyString(), any(), anyString());

        JsonNode after = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(after.get("holder").get("thisDraft").asBoolean()).isTrue();
        assertThat(after.get("holder").get("active").asBoolean()).isTrue();
        assertThat(after.get("recipe").toString()).contains("{{ custom_values.cmo2_sms_1 }}", "{{ custom_values.cmo2_sms_4 }}");

        // The generic publish refuses SMS campaigns.
        call(token, HttpMethod.POST, "/api/assets/" + id + "/deploy", Map.of("platform", "GOHIGHLEVEL")).andExpect(status().isConflict());
    }

    @Test
    void replacingACampaignStillMidDripNeedsConfirmation() throws Exception {
        String token = register();
        long company = company(token);
        Map<String, Slot> store = live(company);
        long first = approved(token, company, null);
        ok(call(token, HttpMethod.POST, "/api/assets/" + first + "/sms/push", null));

        long second = approved(token, company, """
                Campaign: Spring check-in

                ## SMS 1
                Send: day 0
                Text: Hi {{first_name}}, it's Acme Fitness. Spring classes start Monday. Want a spot? Reply STOP to opt out.

                ## SMS 2
                Send: day 1
                Text: Still keen, {{first_name}}? Reply YES and we'll save you a place.
                """);
        String b = "/api/assets/" + second + "/sms/";
        assertThat(ok(call(token, HttpMethod.GET, b + "options", null)).get("holder").get("assetId").asLong()).isEqualTo(first);

        call(token, HttpMethod.POST, b + "push", Map.of("confirmOverwrite", false)).andExpect(status().isConflict());
        assertThat(slotValue(store, "CMO2 SMS 1")).contains("Thanks for reaching out");

        JsonNode pushed = ok(call(token, HttpMethod.POST, b + "push", Map.of("confirmOverwrite", true)));
        assertThat(pushed.get("deployment").get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(pushed.get("notes").get(0).asText()).contains("had 4 texts", "CMO2 SMS 3–4");
        assertThat(pushed.get("deployment").get("settings").get("notes").get(0).asText()).contains("CMO2 SMS 3–4");
        assertThat(slotValue(store, "CMO2 SMS 1")).contains("Spring classes start Monday");
        assertThat(slotValue(store, "CMO2 SMS campaign")).startsWith("Spring check-in · asset " + second);

        JsonNode firstOptions = ok(call(token, HttpMethod.GET, "/api/assets/" + first + "/sms/options", null));
        assertThat(firstOptions.get("holder").get("assetId").asLong()).isEqualTo(second);
        assertThat(firstOptions.get("holder").get("thisDraft").asBoolean()).isFalse();
    }

    @Test
    void aRefusedSlotIsReportedAndTheRestArePushed() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long id = approved(token, company, null);
        doAnswer(i -> {
            throw new GhlApiException(422, "Name already taken");
        }).when(values).create(eq(company), eq("CMO2 SMS 3"), anyString(), any(), anyString());

        JsonNode pushed = ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/push", null));
        assertThat(pushed.get("deployment").get("status").asText()).isEqualTo("FAILED");
        assertThat(pushed.get("deployment").get("failedCount").asInt()).isEqualTo(1);
        assertThat(pushed.get("deployment").get("errorMessage").asText()).contains("CMO2 SMS 3: Name already taken");
        verify(values).create(eq(company), eq("CMO2 SMS 4"), anyString(), any(), anyString());
        assertThat(assets.findById(id).orElseThrow().getStatus()).isEqualTo(AssetStatus.APPROVED);
    }

    @Test
    void textsCanGoIntoTheCustomersManyChatBotFields() throws Exception {
        String token = register();
        long company = company(token);
        long id = approved(token, company, null);
        String mc = "/api/companies/" + company + "/manychat";

        call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/manychat", null).andExpect(status().isConflict());

        when(manyChat.pageInfo("bad-key")).thenThrow(new ManyChatException("ManyChat rejected the API key"));
        call(token, HttpMethod.PUT, mc, Map.of("apiKey", "bad-key")).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, mc, Map.of("apiKey", " ")).andExpect(status().isBadRequest());

        when(manyChat.pageInfo("123:secret-key-9876")).thenReturn(new PageInfo("1", "Acme Fitness"));
        JsonNode connected = ok(call(token, HttpMethod.PUT, mc, Map.of("apiKey", " 123:secret-key-9876 ")));
        assertThat(connected.get("connected").asBoolean()).isTrue();
        assertThat(connected.get("keyLast4").asText()).isEqualTo("9876");
        assertThat(connected.get("pageName").asText()).isEqualTo("Acme Fitness");
        assertThat(connected.toString()).doesNotContain("secret");
        assertThat(manyChatConnections.findAll()).anySatisfy(c -> {
            assertThat(c.getCompanyId()).isEqualTo(company);
            assertThat(c.getApiKeyEnc()).doesNotContain("secret-key");
        });

        when(manyChat.botFields("123:secret-key-9876")).thenReturn(List.of(new BotField(1, "cmo2_sms_1", "text")));
        JsonNode pushed = ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/manychat", null));
        assertThat(pushed.get("fields")).hasSize(5);
        assertThat(pushed.get("notes").get(0).asText()).contains("first_name");
        verify(manyChat, never()).createTextBotField(anyString(), eq("cmo2_sms_1"), anyString());
        verify(manyChat, times(4)).createTextBotField(eq("123:secret-key-9876"), anyString(), anyString());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> set = ArgumentCaptor.forClass(Map.class);
        verify(manyChat).setBotFields(eq("123:secret-key-9876"), set.capture());
        assertThat(set.getValue().keySet()).containsExactly("cmo2_sms_1", "cmo2_sms_2", "cmo2_sms_3", "cmo2_sms_4", "cmo2_sms_campaign");
        assertThat(set.getValue().get("cmo2_sms_1")).startsWith("Hi, it's the team").doesNotContain("{{");
        // ManyChat sends the broadcast, so the draft isn't Published by this.
        assertThat(assets.findById(id).orElseThrow().getStatus()).isEqualTo(AssetStatus.APPROVED);

        JsonNode options = ok(call(token, HttpMethod.GET, "/api/assets/" + id + "/sms/options", null));
        assertThat(options.get("manyChat").get("connected").asBoolean()).isTrue();
        assertThat(options.get("manyChat").get("lastPushAssetId").asLong()).isEqualTo(id);
        assertThat(options.get("manyChat").get("recipe").get(0).asText()).contains("Broadcasting");

        when(manyChat.botFields(anyString())).thenThrow(new ManyChatException("ManyChat returned 500"));
        call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/manychat", null).andExpect(status().isBadGateway());

        call(token, HttpMethod.DELETE, mc, null).andExpect(status().isNoContent());
        assertThat(ok(call(token, HttpMethod.GET, mc, null)).get("connected").asBoolean()).isFalse();
    }

    @Test
    void anotherAgencyGetsNotFoundDraftsMustBeApprovedAndOnlyOwnersAndAdminsPush() throws Exception {
        String token = register();
        long company = company(token);
        long draft = draft(token, company);
        call(token, HttpMethod.GET, "/api/assets/" + draft + "/sms/options", null).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/assets/" + draft + "/sms/push", null).andExpect(status().isConflict());

        long id = approved(token, company, null);
        String a = "/api/assets/" + id + "/sms/";
        String other = register();
        call(other, HttpMethod.GET, a + "options", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "push", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "manychat", null).andExpect(status().isNotFound());
        String mc = "/api/companies/" + company + "/manychat";
        call(other, HttpMethod.GET, mc, null).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, mc, Map.of("apiKey", "123:abc")).andExpect(status().isNotFound());
        call(other, HttpMethod.DELETE, mc, null).andExpect(status().isNotFound());
        verify(manyChat, never()).pageInfo(anyString());

        // Demo connection: the custom values are simulated end to end.
        JsonNode demo = ok(call(token, HttpMethod.POST, a + "push", null));
        assertThat(demo.get("deployment").get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(demo.get("deployment").get("settings").get("slots").get(0).get("fieldKey").asText())
                .isEqualTo("{{ custom_values.cmo2_sms_1 }}");
        verify(values, never()).create(anyLong(), anyString(), anyString(), any(), anyString());

        TenantContext.set(assets.findById(id).orElseThrow().getTenantId(), null);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> sms.options(id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> sms.pushToGhl(id, new SmsPushRequest(true))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> sms.pushToManyChat(id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> manyChatService.status(company)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> manyChatService.connect(company, "123:abc")).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> manyChatService.disconnect(company)).isInstanceOf(AccessDeniedException.class);
        }
        verify(manyChat, never()).setBotFields(anyString(), anyMap());
    }

    @Test
    void theLeadCaptureLinkGoesIntoTheTextsWithTheCampaignsTrackingValues() throws Exception {
        String token = register();
        long company = company(token);
        Map<String, Slot> store = live(company);
        when(ghlForms.forms(company)).thenReturn(List.of(new GhlForms.Form("form123", "Free guide")));
        String capture = "/api/companies/" + company + "/lead-capture";

        // Without a link the demo draft doesn't ask people to tap anything.
        long plain = draft(token, company);
        assertThat(assets.findById(plain).orElseThrow().getContentJson()).doesNotContain("capture_link");

        Map<String, Object> form = new java.util.HashMap<>();
        form.put("mode", "GHL_FORM");
        form.put("formId", "form123");
        ok(call(token, HttpMethod.PUT, capture, form));
        long id = approved(token, company, null);
        assertThat(assets.findById(id).orElseThrow().getContentJson()).contains("{{capture_link}}");
        String link = "https://api.leadconnectorhq.com/widget/form/form123?utm_source=sms&utm_campaign=free-guide-offer";

        JsonNode options = ok(call(token, HttpMethod.GET, "/api/assets/" + id + "/sms/options", null));
        assertThat(options.get("problem").isNull()).isTrue();
        assertThat(options.get("usesLink").asBoolean()).isTrue();
        assertThat(options.get("captureMode").asText()).isEqualTo("GHL_FORM");
        assertThat(options.get("captureLink").asText()).isEqualTo(link);
        assertThat(options.get("texts").get(0).get("ghlText").asText()).contains(link);
        assertThat(options.get("texts").get(0).get("segments").asInt()).isEqualTo(2);

        JsonNode pushed = ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/push", null));
        assertThat(pushed.get("deployment").get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(pushed.get("deployment").get("settings").get("captureLink").asText()).isEqualTo(link);
        assertThat(slotValue(store, "CMO2 SMS 1")).contains("here: " + link + " Reply STOP").doesNotContain("capture_link");

        // A ManyChat link goes into the bot fields as it is.
        when(manyChat.pageInfo("123:mc-key")).thenReturn(new PageInfo("1", "Acme Fitness"));
        ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/manychat", Map.of("apiKey", "123:mc-key")));
        Map<String, Object> mc = new java.util.HashMap<>();
        mc.put("mode", "MANYCHAT");
        mc.put("manyChatUrl", "https://m.me/acmefitness?ref=sms");
        ok(call(token, HttpMethod.PUT, capture, mc));
        when(manyChat.botFields("123:mc-key")).thenReturn(List.of());
        ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/manychat", null));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> set = ArgumentCaptor.forClass(Map.class);
        verify(manyChat).setBotFields(eq("123:mc-key"), set.capture());
        assertThat(set.getValue().get("cmo2_sms_1")).contains("here: https://m.me/acmefitness?ref=sms Reply STOP").startsWith("Hi, it's");

        // With the link removed, a campaign that uses it can't be pushed.
        ok(call(token, HttpMethod.PUT, capture, Map.of("mode", "NONE")));
        assertThat(ok(call(token, HttpMethod.GET, "/api/assets/" + id + "/sms/options", null)).get("problem").asText())
                .contains("lead capture link");
        call(token, HttpMethod.POST, "/api/assets/" + id + "/sms/push", null).andExpect(status().isBadRequest());
    }
}
