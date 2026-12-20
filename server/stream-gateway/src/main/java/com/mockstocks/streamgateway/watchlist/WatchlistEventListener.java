package com.mockstocks.streamgateway.watchlist;

import com.mockstocks.common.model.Topics;
import com.mockstocks.common.model.WatchlistEvent;
import com.mockstocks.common.ws.ServerMessages;
import com.mockstocks.streamgateway.session.ClientSession;
import com.mockstocks.streamgateway.session.SessionRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;

/**
 * Tells a user's other open tabs/devices on this instance that their watchlist changed, so the UI can show
 * "refresh". The tab that made the change ({@code originSessionId}) is skipped. Kafka observation continues
 * user-service's trace from the record's traceparent header.
 */
@Component
public class WatchlistEventListener {

    private static final Logger log = LoggerFactory.getLogger(WatchlistEventListener.class);

    private final JsonMapper json;
    private final SessionRegistry registry;

    public WatchlistEventListener(JsonMapper json, SessionRegistry registry) {
        this.json = json;
        this.registry = registry;
    }

    @KafkaListener(id = "watchlist-events", idIsGroup = false, topics = Topics.WATCHLIST_EVENTS)
    public void onEvent(ConsumerRecord<String, String> record) {
        WatchlistEvent event;
        try {
            event = json.readValue(record.value(), WatchlistEvent.class);
        } catch (RuntimeException e) {
            log.warn("Skipping unreadable watchlist event partition={} offset={}: {}",
                    record.partition(), record.offset(), e.toString());
            return;
        }
        int notified = 0;
        int skippedOrigin = 0;
        for (ClientSession s : registry.sessionsOf(event.userId())) {
            if (Objects.equals(s.sid(), event.originSessionId())) {
                skippedOrigin++;
            } else if (s.emit(ServerMessages.WatchlistChanged.of(event.action(), event.symbol()))) {
                notified++;
            }
        }
        if (notified + skippedOrigin > 0) {
            log.info("Watchlist event eventId={} userId={} symbol={} action={} notified={} skippedOrigin={}",
                    event.eventId(), event.userId(), event.symbol(), event.action(), notified, skippedOrigin);
        } else {
            log.debug("Watchlist event eventId={} userId={}: no sessions on this instance", event.eventId(), event.userId());
        }
    }
}
