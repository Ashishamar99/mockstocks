package com.mockstocks.streamgateway.session;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SessionRegistryTest {

    private final SessionRegistry registry = new SessionRegistry();

    private ClientSession session(String id, String user) {
        return new ClientSession(id, user, "tab-" + id, null, JsonMapper.builder().build(), s -> { });
    }

    @Test
    void indexesBySymbolAndUserAndCleansUpOnDisconnect() {
        ClientSession a = session("a", "u1");
        ClientSession b = session("b", "u1");
        registry.register(a);
        registry.register(b);
        assertThat(registry.subscribe(a, List.of("JIO", "TCS"))).containsExactly("JIO", "TCS");
        assertThat(registry.subscribe(a, List.of("JIO", "INFY"))).containsExactly("INFY");
        registry.subscribe(b, List.of("JIO"));

        assertThat(registry.subscribers("JIO")).containsExactlyInAnyOrder(a, b);
        assertThat(registry.sessionsOf("u1")).containsExactlyInAnyOrder(a, b);
        assertThat(registry.subscriptionCount()).isEqualTo(4);

        registry.unregister(a);
        assertThat(registry.subscribers("JIO")).containsExactly(b);
        assertThat(registry.subscribers("TCS")).isEmpty();
        assertThat(registry.sessionsOf("u1")).containsExactly(b);
        assertThat(registry.subscriptionCount()).isEqualTo(1);
    }

    @Test
    void unsubscribeOnlyReportsWhatWasSubscribed() {
        ClientSession a = session("a", "u1");
        registry.register(a);
        registry.subscribe(a, List.of("JIO"));
        assertThat(registry.unsubscribe(a, List.of("JIO", "TCS"))).containsExactly("JIO");
        assertThat(registry.subscribers("JIO")).isEmpty();
    }
}
