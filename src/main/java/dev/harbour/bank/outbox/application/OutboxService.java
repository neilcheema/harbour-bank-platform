package dev.harbour.bank.outbox.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.harbour.bank.outbox.api.EventOutbox;
import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.domain.OutboxRepository;
import dev.harbour.bank.shared.events.DomainEvent;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService implements EventOutbox {

    private final OutboxRepository outbox;
    private final ObjectMapper json;
    private final Clock clock;

    public OutboxService(OutboxRepository outbox, ObjectMapper json, Clock clock) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
    }

    /**
     * MANDATORY, like {@code AccountDirectory.lockForPosting}: the event must join the transaction of the
     * change it describes. Called with no transaction, Spring refuses instead of quietly writing an event
     * that could outlive a rolled-back change (or the reverse).
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(DomainEvent event) {
        String payload;
        try {
            payload = json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            // A bug in the event class, not a runtime condition: fail the whole transaction loudly.
            throw new IllegalStateException("Cannot serialize event " + event.eventType(), e);
        }
        outbox.append(new OutboxMessage(
                UUID.randomUUID(),
                event.aggregateType(),
                event.aggregateId(),
                event.eventType(),
                event.topic(),
                payload,
                clock.instant(),
                0));
    }
}
