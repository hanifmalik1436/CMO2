package com.cmo2.integrations.gohighlevel.capability;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.core.PlatformCredentials;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlCustomValues;
import com.cmo2.integrations.gohighlevel.GhlCustomValues.Slot;
import com.cmo2.integrations.gohighlevel.GhlGateway;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CreateCustomValue;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** SMS text slots (custom values) and SMS numbers through the capability registry. */
class GhlSmsActionsTest {

    private final PlatformConnectionRepository connectionRepo = mock(PlatformConnectionRepository.class);
    private final ConnectionService connectionService = mock(ConnectionService.class);
    private final GhlGateway gateway = mock(GhlGateway.class);
    private final ObjectMapper json = new ObjectMapper();
    private GhlCustomValues values;
    private GhlVoice voice;

    @BeforeEach
    void setUp() {
        GhlActionExecutor executor = new GhlActionExecutor(new CapabilityGuard(), connectionRepo, connectionService, gateway,
                mock(AuditService.class));
        values = new GhlCustomValues(executor, connectionRepo, connectionService, mock(GoHighLevelConnector.class));
        voice = new GhlVoice(executor);
        PlatformConnection conn = new PlatformConnection();
        when(connectionRepo.findFirstByCompanyIdAndPlatform(7L, Platform.GOHIGHLEVEL)).thenReturn(Optional.of(conn));
        when(connectionService.credentials(conn))
                .thenReturn(PlatformCredentials.oauth("loc-token", "loc1", Instant.now().plusSeconds(3600)));
    }

    @Test
    void createsACustomValueAndReadsBackItsFieldKey() throws Exception {
        assertThat(GhlCapability.CREATE_CUSTOM_VALUE.tier).isEqualTo(RiskTier.REVERSIBLE_WRITE);
        assertThatThrownBy(() -> new CreateCustomValue(" ", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreateCustomValue("n".repeat(101), "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> values.create(7L, "CMO2 SMS 1", "x".repeat(50_001), Actor.HUMAN, "asset:1"))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(gateway);

        when(gateway.post(eq("/locations/loc1/customValues"), any(), eq("loc-token"), eq("loc1"))).thenReturn(json.readTree(
                "{\"customValue\":{\"id\":\"cv1\",\"name\":\"CMO2 SMS 1\",\"fieldKey\":\"{{ custom_values.cmo2_sms_1 }}\"}}"));
        Slot slot = values.create(7L, " CMO2 SMS 1 ", "Hi {{contact.first_name}}", Actor.HUMAN, "asset:1");
        assertThat(slot).isEqualTo(new Slot("cv1", "CMO2 SMS 1", "{{ custom_values.cmo2_sms_1 }}", "Hi {{contact.first_name}}"));
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/locations/loc1/customValues"), body.capture(), anyString(), anyString());
        assertThat(body.getValue()).isEqualTo(Map.of("name", "CMO2 SMS 1", "value", "Hi {{contact.first_name}}"));
    }

    @Test
    void updatesSendTheNameBecauseGhlRefusesAnUpdateWithoutIt() throws Exception {
        values.update(7L, "cv1", "CMO2 SMS 1", "New text", Actor.HUMAN, "asset:1");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).put(eq("/locations/loc1/customValues/cv1"), body.capture(), eq("loc-token"), eq("loc1"));
        assertThat(body.getValue()).isEqualTo(Map.of("name", "CMO2 SMS 1", "value", "New text"));

        // Callers that only know the id (experiments) get the current name looked up first.
        when(gateway.get(eq("/locations/loc1/customValues"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"customValues\":[{\"id\":\"cv2\",\"name\":\"Hero headline\",\"value\":\"Old\"}]}"));
        values.update(7L, "cv2", "Storm damage? Free roof check", Actor.AGENT, "experiment:3");
        verify(gateway).put(eq("/locations/loc1/customValues/cv2"), body.capture(), anyString(), anyString());
        assertThat(body.getValue()).isEqualTo(Map.of("name", "Hero headline", "value", "Storm damage? Free roof check"));
        assertThatThrownBy(() -> values.update(7L, "gone", "x", Actor.AGENT, "experiment:3")).isInstanceOf(ApiException.class);
    }

    @Test
    void listsFullValuesAndOnlyNumbersThatCanText() throws Exception {
        when(gateway.get(eq("/locations/loc1/customValues"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"customValues\":[{\"id\":\"cv1\",\"name\":\"CMO2 SMS 1\",\"fieldKey\":\"{{ custom_values.cmo2_sms_1 }}\",\"value\":\""
                        + "x".repeat(400) + "\"},{\"id\":\"cv2\",\"name\":\"Old\"},{\"name\":\"no id\"}]}"));
        assertThat(values.slots(7L, Actor.HUMAN)).containsExactly(
                new Slot("cv1", "CMO2 SMS 1", "{{ custom_values.cmo2_sms_1 }}", "x".repeat(400)),
                new Slot("cv2", "Old", null, ""));

        when(gateway.get(eq("/phone-system/numbers/location/loc1"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"numbers\":[{\"phoneNumber\":\"+15550001\",\"capabilities\":{\"sms\":true,\"voice\":true}},"
                        + "{\"phoneNumber\":\"+15550002\",\"friendlyName\":\"Calls only\",\"capabilities\":{\"sms\":false,\"voice\":true}}]}"));
        assertThat(voice.smsNumbers(7L)).extracting(GhlVoice.Option::id).containsExactly("+15550001");
        assertThat(voice.numbers(7L)).hasSize(2);
    }
}
