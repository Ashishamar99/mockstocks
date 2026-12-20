package com.mockstocks.user.watchlist;

import com.mockstocks.common.model.WatchlistAction;
import com.mockstocks.common.symbols.SymbolCatalog;
import com.mockstocks.user.UserServiceProperties;
import com.mockstocks.user.users.UserEntity;
import com.mockstocks.user.users.UserRepository;
import com.mockstocks.user.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WatchlistServiceTest {

    private final WatchlistRepository watchlist = mock(WatchlistRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final UUID userId = UUID.randomUUID();
    private final WatchlistService service = new WatchlistService(watchlist, users, SymbolCatalog.load(), events,
            new UserServiceProperties(new UserServiceProperties.Jwt("x".repeat(32), Duration.ofMinutes(60)),
                    new UserServiceProperties.Watchlist(100)));

    @BeforeEach
    void user() {
        when(users.lockById(userId)).thenReturn(Optional.of(
                new UserEntity(userId, "Ash", "ash@example.com", "hash", Instant.now())));
        when(watchlist.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void addNormalizesSymbolAndPublishesEvent() {
        var item = service.add(userId, " jio ", "tab-1");
        assertThat(item.symbol()).isEqualTo("JIO");
        assertThat(item.name()).isEqualTo("Jio Platforms (demo)");
        verify(events).publishEvent(new WatchlistChanged(userId, "JIO", WatchlistAction.ADDED, "tab-1"));
    }

    @Test
    void unknownSymbolIs404() {
        assertThatThrownBy(() -> service.add(userId, "NOPE123", null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(events, never()).publishEvent(any());
    }

    @Test
    void duplicateIs409() {
        when(watchlist.existsById(new WatchlistEntryId(userId, "JIO"))).thenReturn(true);
        assertThatThrownBy(() -> service.add(userId, "JIO", null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void hundredAndFirstSymbolIs422() {
        when(watchlist.countByIdUserId(userId)).thenReturn(100L);
        assertThatThrownBy(() -> service.add(userId, "JIO", null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(422));
        verify(watchlist, never()).save(any());
    }

    @Test
    void removingAbsentSymbolIs404() {
        assertThatThrownBy(() -> service.remove(userId, "JIO", null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
