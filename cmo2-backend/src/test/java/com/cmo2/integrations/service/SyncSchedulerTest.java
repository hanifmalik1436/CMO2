package com.cmo2.integrations.service;

import com.cmo2.integrations.domain.PlatformConnection;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SyncSchedulerTest {

    private final ConnectionService connections = mock(ConnectionService.class);
    private final SyncScheduler scheduler = new SyncScheduler(null, null, connections, 15);
    private final Instant now = Instant.parse("2026-10-28T12:00:00Z");

    private PlatformConnection conn(String authMode, Duration sinceLastSync) {
        PlatformConnection c = new PlatformConnection();
        c.setAuthMode(authMode);
        c.setLastSyncAt(sinceLastSync == null ? null : now.minus(sinceLastSync));
        return c;
    }

    @Test
    void liveSubAccountsSyncEveryFifteenMinutesHoweverTheyConnect() {
        when(connections.isLive(any())).thenReturn(true);
        for (String mode : List.of(ConnectionService.AUTH_MODE_GHL_AGENCY, "API_KEY")) {
            assertThat(scheduler.due(conn(mode, Duration.ofMinutes(5)), now)).isFalse();
            assertThat(scheduler.due(conn(mode, Duration.ofMinutes(15)), now)).isTrue();
            assertThat(scheduler.due(conn(mode, null), now)).isTrue();
        }
    }

    @Test
    void demoConnectionsKeepTheSweepsPace() {
        when(connections.isLive(any())).thenReturn(false);
        assertThat(scheduler.due(conn("API_KEY", Duration.ofSeconds(30)), now)).isTrue();
    }
}
