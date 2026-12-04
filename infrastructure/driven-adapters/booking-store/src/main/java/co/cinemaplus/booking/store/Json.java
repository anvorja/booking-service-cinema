package co.cinemaplus.booking.store;

import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Columnas json. */
@Component
public class Json {
    private final JsonMapper mapper;

    public Json(JsonMapper mapper) {
        this.mapper = mapper;
    }

    Map<String, Object> read(String column) {
        return column == null ? Map.of() : mapper.readValue(column, new TypeReference<>() { });
    }

    String write(Map<String, Object> value) {
        return mapper.writeValueAsString(value);
    }
}
