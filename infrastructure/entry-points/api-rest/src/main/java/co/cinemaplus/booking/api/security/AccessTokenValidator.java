package co.cinemaplus.booking.api.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** Solo tokens de acceso, con dueño y vencimiento, y que no se hayan revocado al cerrar sesión. */
@Component
public class AccessTokenValidator implements OAuth2TokenValidator<Jwt> {
    private static final Logger log = LoggerFactory.getLogger(AccessTokenValidator.class);
    private static final String ACCESS = "access";

    private final StringRedisTemplate redis;

    public AccessTokenValidator(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        // Sin tipo no se da por acceso: el refresh dura 7 días y solo sirve en auth-service.
        final boolean valid = ACCESS.equals(token.getClaimAsString("type")) && token.getSubject() != null
                && token.getExpiresAt() != null && !isRevoked(token.getTokenValue());
        return valid ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    /** La misma clave que guarda auth-service. Sin Redis no se bloquea a nadie. */
    private boolean isRevoked(String token) {
        try {
            return Boolean.TRUE.equals(redis.hasKey("blacklist:" + sha256(token)));
        } catch (DataAccessException e) {
            log.warn("Redis no disponible: no se comprueban los tokens revocados");
            return false;
        }
    }

    private static String sha256(String value) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
