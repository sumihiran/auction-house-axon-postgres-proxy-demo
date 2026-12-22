package me.sumihiran.auctionhouse.http;

import static java.util.stream.Collectors.toMap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import me.sumihiran.auctionhouse.rules.Command;
import me.sumihiran.auctionhouse.rules.Decision;
import me.sumihiran.auctionhouse.rules.DomainEvent;
import me.sumihiran.auctionhouse.rules.Refusal;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON that the {@link HttpApi} and its clients exchange.
 *
 * <p>A decision is {@code {"accepted": [{"type": "BidPlaced", "event": {...}}]}} or
 * {@code {"refused": "BID_TOO_LOW"}}.
 */
public final class Json {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Map<String, Class<? extends Command>> COMMANDS = byName(Command.class);
    private static final Map<String, Class<? extends DomainEvent>> EVENTS = byName(DomainEvent.class);

    private Json() {}

    private static <T> Map<String, Class<? extends T>> byName(Class<T> sealed) {
        return Arrays.stream(sealed.getPermittedSubclasses())
                .collect(toMap(Class::getSimpleName, type -> type.asSubclass(sealed)));
    }

    /**
     * Find the type of a command.
     *
     * @param name the simple name of the type, such as {@code PlaceBid}
     * @return the type, or an empty {@code Optional} if there is no such command
     */
    static Optional<Class<? extends Command>> commandType(String name) {
        return Optional.ofNullable(COMMANDS.get(name));
    }

    /**
     * Read a command, all of whose fields have to be there.
     *
     * @throws tools.jackson.core.JacksonException if the JSON isn't such a command
     */
    static Command readCommand(byte[] json, Class<? extends Command> type) {
        return MAPPER.readerFor(type)
                .with(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .readValue(json);
    }

    static byte[] write(Decision decision) {
        return write(switch (decision) {
            case Decision.Accepted(var events) -> Map.of("accepted", events.stream()
                    .map(event -> Map.of("type", event.getClass().getSimpleName(), "event", event)).toList());
            case Decision.Refused(var reason) -> Map.of("refused", reason);
        });
    }

    /**
     * Read a decision.
     *
     * @param json the decision as the {@link HttpApi} sends it
     * @return the decision
     */
    public static Decision readDecision(byte[] json) {
        JsonNode decision = MAPPER.readTree(json);
        if (decision.has("refused")) {
            return Decision.refuse(Refusal.valueOf(decision.get("refused").asString()));
        }
        List<DomainEvent> events = new ArrayList<>();
        for (JsonNode event : decision.required("accepted")) {
            events.add(MAPPER.treeToValue(event.required("event"), EVENTS.get(event.required("type").asString())));
        }
        return new Decision.Accepted(events);
    }

    /**
     * Write any other value.
     *
     * @param value the value to write
     * @return the JSON
     */
    public static byte[] write(Object value) {
        return MAPPER.writeValueAsBytes(value);
    }

    /**
     * Read any other value.
     *
     * @param <T> the type of the value
     * @param json the JSON to read
     * @param type the type to read it as
     * @return the value
     */
    public static <T> T read(byte[] json, TypeReference<T> type) {
        return MAPPER.readValue(json, type);
    }
}
