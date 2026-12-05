package co.cinemaplus.booking.consumer;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Valida cada evento contra el schema de su topic antes de procesarlo. Las copias de los schemas
 * ({@code resources/schemas}) vienen de kafka-schemas-cinema: se actualizan allá con copias.py, no a mano aquí.
 *
 * <p>Lector tolerante, igual que los servicios en Python: se exigen los campos obligatorios, los tipos y los enums,
 * pero un campo que no está en el schema se ignora y no se revisa el formato de los textos.
 */
@Component
public class EventContracts {
    private static final List<String> NOT_CHECKED = List.of("additionalProperties", "format");

    private final JsonMapper json;
    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7);
    private final Map<String, Schema> schemas = new ConcurrentHashMap<>();

    public EventContracts(JsonMapper json) {
        this.json = json;
    }

    /** El evento ya leído. Si no es JSON o no cumple el schema lanza InvalidEventException: nunca uno a medias. */
    public JsonNode checked(String topic, String message) {
        return check(topic, read(topic, message));
    }

    /** Solo lo lee, sin revisar el schema. Lanza InvalidEventException si no es JSON. */
    public JsonNode read(String topic, String message) {
        final JsonNode event;
        try {
            event = json.readTree(message == null ? "" : message);
        } catch (JacksonException notJson) {
            throw new InvalidEventException(topic + ": no es JSON");
        }
        if (event == null || event.isMissingNode()) {
            throw new InvalidEventException(topic + ": está vacío");
        }
        return event;
    }

    /** El mismo evento si cumple el schema de su topic. */
    public JsonNode check(String topic, JsonNode event) {
        final List<Error> errors = schemas.computeIfAbsent(topic, this::load).validate(event);
        if (!errors.isEmpty()) {
            throw new InvalidEventException(topic + " no cumple su schema en " + describe(errors.getFirst()));
        }
        return event;
    }

    /** Dónde y qué regla falló, sin el valor recibido: puede traer datos personales y este texto va a los logs. */
    private static String describe(Error error) {
        final String where = error.getInstanceLocation().toString();
        final String rule = "required".equals(error.getKeyword()) ? "falta " + error.getProperty() : error.getKeyword();
        return where + ": " + rule;
    }

    private Schema load(String topic) {
        final String path = "/schemas/" + topic + "-value.json";
        try (InputStream file = EventContracts.class.getResourceAsStream(path)) {
            if (file == null) {
                throw new IllegalStateException("No hay schema para " + topic + " en " + path);
            }
            return registry.getSchema(tolerant(json.readTree(file)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Quita las reglas que no se revisan. Los nombres de los campos no se tocan, aunque uno se llame "format". */
    private static JsonNode tolerant(JsonNode schema) {
        if (schema instanceof ObjectNode object) {
            object.remove(NOT_CHECKED);
            object.path("properties").forEach(EventContracts::tolerant);
            tolerant(object.path("items"));
        }
        return schema;
    }

    /** El evento no cumple el schema de su topic: reintentar no sirve, se aparta en la cola de errores. */
    public static class InvalidEventException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        InvalidEventException(String message) {
            super(message);
        }
    }
}
