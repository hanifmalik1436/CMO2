package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.GhlCustomerService.AddIndividualRequest;
import com.cmo2.integrations.gohighlevel.GhlOAuthClient.TokenGrant;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Customers with their own GHL account, beside the agency's: adding, listing and the no-duplicates rule. */
@SpringBootTest(properties = "cmo2.integrations.gohighlevel.demo-mode=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IndividualCustomerFlowTest {

    private static final String KEY = "pit-secret-9876";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    GhlCustomerService customers;

    @MockBean
    GhlOAuthClient oauth;
    @MockBean
    GhlGateway gateway;

    private String agencyId;
    private String loc;

    @BeforeEach
    void stubGhl() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        agencyId = "comp-" + suffix;
        loc = "loc-" + suffix;
        JsonNode location = json.readTree("{\"location\":{\"id\":\"" + loc + "\",\"name\":\"Own GHL Co\"}}");
        when(gateway.get(eq("/locations/" + loc), anyMap(), eq(KEY), eq(loc))).thenReturn(location);
        when(gateway.get(eq("/locations/" + loc), anyMap(), eq("loc-at"), eq(loc))).thenReturn(location);
        when(gateway.get(eq("/locations/" + loc), anyMap(), eq("bad-key"), eq(loc)))
                .thenThrow(new GhlApiException(401, "Invalid token"));
        when(gateway.get(eq("/locations/search"), anyMap(), anyString(), eq(agencyId)))
                .thenReturn(json.readTree("{\"locations\":[{\"id\":\"" + loc + "\",\"name\":\"Own GHL Co\"}]}"));
        when(oauth.exchangeAgencyCode("code")).thenReturn(new TokenGrant("agency-at", "agency-rt",
                Instant.now().plusSeconds(86_000), null, "Company", agencyId, null));
        when(oauth.mintLocationToken(anyString(), eq(agencyId), eq(loc))).thenReturn(
                new TokenGrant("loc-at", null, Instant.now().plusSeconds(86_000), null, "Location", agencyId, loc));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        String email = "ind." + UUID.randomUUID() + "@example.com";
        String token = json.readTree(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"superSecret123","fullName":"Owner","organizationName":"Agency %s"}
                """.formatted(email, email))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("accessToken").asText();
        send(token, "/api/billing/simulate-activation", "{\"plan\":\"ENTERPRISE\"}").andExpect(status().isOk());
        return token;
    }

    private ResultActions send(String token, String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions read(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + token));
    }

    private ResultActions add(String token, String name, String key) throws Exception {
        return send(token, "/api/ghl/customers/individual",
                "{\"name\":\"" + name + "\",\"locationId\":\"" + loc + "\",\"apiKey\":\"" + key + "\"}");
    }

    private long createCompany(String token, String name) throws Exception {
        return json.readTree(send(token, "/api/companies", "{\"name\":\"" + name + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private ResultActions connectByKey(String token, long company) throws Exception {
        return send(token, "/api/companies/" + company + "/integrations",
                "{\"platform\":\"GOHIGHLEVEL\",\"apiKey\":\"" + KEY + "\",\"locationId\":\"" + loc + "\"}");
    }

    @Test
    void anIndividualCustomerIsAddedWithoutAnAgencyAndTheKeyIsNeverReturned() throws Exception {
        String token = register();
        add(token, "Own GHL Co", KEY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerType").value("INDIVIDUAL"))
                .andExpect(jsonPath("$.health").value("GREEN"))
                .andExpect(jsonPath("$.maskedKey").value("••••9876"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(KEY))));

        read(token, "/api/ghl/customers").andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].locationId").value(loc));
        read(token, "/api/companies").andExpect(jsonPath("$[0].customerType").value("INDIVIDUAL"));
    }

    @Test
    void aRejectedKeySavesNothing() throws Exception {
        String token = register();
        add(token, "Own GHL Co", "bad-key").andExpect(status().isBadRequest());
        read(token, "/api/companies").andExpect(jsonPath("$.length()").value(0));
        add(token, "Own GHL Co", KEY).andExpect(status().isCreated());
    }

    @Test
    void oneSubAccountCannotBeAddedTwiceByAnyRoute() throws Exception {
        String token = register();
        send(token, "/api/ghl/agency/connect", "{\"code\":\"code\"}").andExpect(status().isOk());
        connectByKey(token, createCompany(token, "By key")).andExpect(status().isCreated());

        // The Integrations page's key now counts, for the agency's Enable and for both key routes.
        send(token, "/api/ghl/sub-accounts/" + loc + "/enable", "").andExpect(status().isConflict());
        add(token, "Again", KEY).andExpect(status().isConflict());
        connectByKey(token, createCompany(token, "Second")).andExpect(status().isConflict());
        read(token, "/api/ghl/sub-accounts")
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].customerType").value("INDIVIDUAL"));
    }

    @Test
    void anEnabledSubAccountIsAnAgencyCustomer() throws Exception {
        String token = register();
        send(token, "/api/ghl/agency/connect", "{\"code\":\"code\"}").andExpect(status().isOk());
        send(token, "/api/ghl/sub-accounts/" + loc + "/enable", "").andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerType").value("AGENCY"));
        read(token, "/api/ghl/customers")
                .andExpect(jsonPath("$[0].customerType").value("AGENCY"))
                .andExpect(jsonPath("$[0].maskedKey").value("via agency"));
        add(token, "Again", KEY).andExpect(status().isConflict());
    }

    @Test
    void anotherAgencySeesNothingAndCannotTakeTheSubAccount() throws Exception {
        String a = register();
        String b = register();
        long company = json.readTree(add(a, "Own GHL Co", KEY).andReturn().getResponse().getContentAsString())
                .get("companyId").asLong();

        read(b, "/api/ghl/customers").andExpect(jsonPath("$.length()").value(0));
        read(b, "/api/companies/" + company).andExpect(status().isNotFound());
        add(b, "Mine now", KEY).andExpect(status().isConflict());
        read(b, "/api/companies").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void badInputIsRefused() throws Exception {
        String token = register();
        send(token, "/api/ghl/customers/individual", "{\"name\":\"X\",\"locationId\":\"bad.id!\",\"apiKey\":\"k\"}")
                .andExpect(status().isBadRequest());
        send(token, "/api/ghl/customers/individual", "{\"name\":\" \",\"locationId\":\"" + loc + "\",\"apiKey\":\"\"}")
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/ghl/customers")).andExpect(status().isUnauthorized());
    }

    @Test
    void onlyTheOwnerOrAnAdminCanListOrAdd() {
        TenantContext.set(1L, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "strategist", null, List.of(new SimpleGrantedAuthority("ROLE_STRATEGIST"))));
        assertThatThrownBy(() -> customers.listCustomers()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> customers.addIndividual(new AddIndividualRequest("X", null, loc, KEY)))
                .isInstanceOf(AccessDeniedException.class);
    }
}
