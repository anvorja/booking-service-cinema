package co.cinemaplus.booking.store;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class DatabaseConfig {
    private static final int DEFAULT_PORT = 5432;
    /** El mismo bloqueo que la versión en Python: dos réplicas no crean el esquema a la vez. */
    private static final String SCHEMA_LOCK = "SELECT pg_advisory_xact_lock(72000001)";

    @Bean
    public DataSource dataSource(DatabaseSettings settings) {
        final URI url = URI.create(settings.url());
        final String[] credentials = url.getRawUserInfo().split(":", 2);
        final String query = url.getRawQuery() == null ? "" : "?" + url.getRawQuery();
        final int port = url.getPort() < 0 ? DEFAULT_PORT : url.getPort();
        final HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl("jdbc:postgresql://%s:%d%s%s".formatted(url.getHost(), port, url.getPath(), query));
        dataSource.setUsername(decode(credentials[0]));
        dataSource.setPassword(decode(credentials[1]));
        return dataSource;
    }

    @Bean
    public SchemaReady schemaReady(DataSource dataSource, DatabaseSettings settings, TransactionTemplate transaction) {
        if (settings.migrateOnStart()) {
            transaction.executeWithoutResult(status -> createSchema(new JdbcTemplate(dataSource)));
        }
        return new SchemaReady();
    }

    private static void createSchema(JdbcTemplate jdbc) {
        jdbc.execute(SCHEMA_LOCK);
        jdbc.execute(readSchema());
    }

    /** Se ejecuta de una vez: tiene bloques que no se pueden separar por ";". */
    private static String readSchema() {
        try {
            return new ClassPathResource("schema-booking.sql").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    /** Marca que el esquema existe. */
    public record SchemaReady() { }
}
