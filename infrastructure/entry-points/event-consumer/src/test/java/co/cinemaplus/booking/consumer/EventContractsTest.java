package co.cinemaplus.booking.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.cinemaplus.booking.consumer.EventContracts.InvalidEventException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.annotation.KafkaListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class EventContractsTest {
    private static final String SECRET = "secreto";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EventContracts contracts = new EventContracts(JSON);

    /** Los topics que escucha BookingListener, leídos de su anotación: un topic nuevo sin schema hace fallar esto. */
    static Stream<String> topics() throws NoSuchMethodException {
        final KafkaListener listener = BookingListener.class.getMethod("on", org.apache.kafka.clients.consumer.ConsumerRecord.class)
                .getAnnotation(KafkaListener.class);
        return Arrays.stream(listener.topics());
    }

    @ParameterizedTest
    @MethodSource("topics")
    void validEvent_withUnknownField_shouldPass(String topic) throws IOException {
        final ObjectNode event = (ObjectNode) example(schema(topic));
        event.put("campo_que_aun_no_conoce", 1);

        assertThat(contracts.checked(topic, event.toString())).isEqualTo(event);
    }

    @ParameterizedTest
    @MethodSource("topics")
    void missingRequiredField_shouldBeRejectedWithoutShowingValues(String topic) throws IOException {
        for (final JsonNode field : schema(topic).path("required")) {
            final ObjectNode event = (ObjectNode) example(schema(topic));
            event.remove(field.asString());

            assertThatThrownBy(() -> contracts.checked(topic, event.toString()))
                    .isInstanceOf(InvalidEventException.class)
                    .hasMessageContaining(field.asString())
                    .hasMessageNotContaining(SECRET);
        }
    }

    @ParameterizedTest
    @MethodSource("topics")
    void wrongType_shouldBeRejectedWithoutShowingTheValue(String topic) throws IOException {
        final ObjectNode event = (ObjectNode) example(schema(topic));
        event.putArray(schema(topic).path("required").get(0).asString()).add(SECRET);

        assertThatThrownBy(() -> contracts.checked(topic, event.toString()))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageNotContaining(SECRET);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"no es json", "", "[1, 2]", "7"})
    void messageThatIsNotAnEvent_shouldBeRejected(String message) {
        assertThatThrownBy(() -> contracts.checked("payment.failed", message)).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void topicWithoutSchema_shouldFailLoudly() {
        assertThatThrownBy(() -> contracts.checked("topic.sin.schema", "{}")).isInstanceOf(IllegalStateException.class);
    }

    private static JsonNode schema(String topic) throws IOException {
        try (InputStream file = EventContractsTest.class.getResourceAsStream("/schemas/" + topic + "-value.json")) {
            return JSON.readTree(file);
        }
    }

    /** Un valor mínimo que cumple el schema: solo los campos obligatorios. */
    private static JsonNode example(JsonNode schema) {
        if (schema.has("enum")) {
            return schema.get("enum").get(0);
        }
        final String type = type(schema);
        return switch (type) {
            case "object" -> {
                final ObjectNode object = JSON.createObjectNode();
                schema.path("required").forEach(field ->
                        object.set(field.asString(), example(schema.path("properties").path(field.asString()))));
                yield object;
            }
            case "array" -> schema.has("items") ? JSON.createArrayNode().add(example(schema.get("items"))) : JSON.createArrayNode();
            case "string" -> JSON.getNodeFactory().stringNode(switch (schema.path("format").asString("")) {
                case "email" -> "secreto@cinemaplus.co";
                case "date-time" -> "2026-12-05T10:00:00Z";
                case "date" -> "2026-12-05";
                default -> SECRET;
            });
            case "integer" -> JSON.getNodeFactory().numberNode(7);
            case "number" -> JSON.getNodeFactory().numberNode(7.5);
            case "boolean" -> JSON.getNodeFactory().booleanNode(true);
            default -> throw new IllegalArgumentException(type);
        };
    }

    private static String type(JsonNode schema) {
        final JsonNode type = schema.path("type");
        if (type.isArray()) {
            for (final JsonNode option : type) {
                if (!"null".equals(option.asString())) {
                    return option.asString();
                }
            }
        }
        return type.asString("object");
    }
}
