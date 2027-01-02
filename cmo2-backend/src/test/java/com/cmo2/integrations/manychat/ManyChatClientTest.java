package com.cmo2.integrations.manychat;

import com.cmo2.integrations.manychat.ManyChatClient.ManyChatException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ManyChatClientTest {

    private static final String BASE = "https://manychat.test";
    private static final String OK = "{\"status\":\"success\"}";

    private MockRestServiceServer server;
    private ManyChatClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ManyChatClient(builder);
    }

    @Test
    void readsTheAccountAndItsBotFieldsWithTheKey() {
        server.expect(requestTo(BASE + "/fb/page/getInfo")).andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer 123:abc"))
                .andRespond(withSuccess("{\"status\":\"success\",\"data\":{\"id\":42,\"name\":\"Acme Fitness\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/fb/page/getBotFields")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"success\",\"data\":[{\"id\":7,\"name\":\"cmo2_sms_1\",\"type\":\"text\",\"value\":\"hi\"}]}",
                        MediaType.APPLICATION_JSON));

        ManyChatClient.PageInfo page = client.pageInfo("123:abc");
        assertThat(page.id()).isEqualTo("42");
        assertThat(page.name()).isEqualTo("Acme Fitness");
        assertThat(client.botFields("123:abc")).containsExactly(new ManyChatClient.BotField(7, "cmo2_sms_1", "text"));
        server.verify();
    }

    @Test
    void createsTextFieldsAndSetsThemTwentyAtATime() {
        server.expect(requestTo(BASE + "/fb/page/createBotField")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.name").value("cmo2_sms_1")).andExpect(jsonPath("$.type").value("text"))
                .andRespond(withSuccess("{\"status\":\"success\",\"data\":{\"field\":{\"id\":9}}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/fb/page/setBotFields")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.fields.length()").value(20))
                .andExpect(jsonPath("$.fields[0].field_name").value("f1"))
                .andExpect(jsonPath("$.fields[0].field_value").value("v1"))
                .andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/fb/page/setBotFields"))
                .andExpect(jsonPath("$.fields.length()").value(1))
                .andExpect(jsonPath("$.fields[0].field_name").value("f21"))
                .andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        client.createTextBotField("k", "cmo2_sms_1", "Approved SMS text");
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 1; i <= 21; i++) values.put("f" + i, "v" + i);
        client.setBotFields("k", values);
        server.verify();
    }

    @Test
    void refusalsBecomeMessagesTheOwnerCanRead() {
        server.expect(requestTo(BASE + "/fb/page/getInfo")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(BASE + "/fb/page/createBotField")).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON).body("{\"status\":\"error\",\"message\":\"Field already exists\"}"));
        server.expect(requestTo(BASE + "/fb/page/setBotFields"))
                .andRespond(withSuccess("{\"status\":\"error\",\"message\":\"Wrong field\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.pageInfo("bad")).isInstanceOf(ManyChatException.class).hasMessageContaining("rejected the API key");
        assertThatThrownBy(() -> client.createTextBotField("k", "x", "d")).hasMessage("ManyChat returned 400: Field already exists");
        assertThatThrownBy(() -> client.setBotFields("k", Map.of("a", "b"))).hasMessage("ManyChat: Wrong field");
    }
}
