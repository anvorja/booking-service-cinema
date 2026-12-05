package co.cinemaplus.booking.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

class AccessTokenValidatorTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AccessTokenValidator validator = new AccessTokenValidator(redis);

    private static Jwt.Builder token() {
        return Jwt.withTokenValue("token").header("alg", "RS256").subject("ana@example.com").claim("type", "access")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
    }

    @Test
    void anAccessToken_shouldPass() {
        when(redis.hasKey(anyString())).thenReturn(false);

        assertThat(validator.validate(token().build()).hasErrors()).isFalse();
    }

    @Test
    void withoutType_shouldNotBeTakenAsAccess() {
        final Jwt withoutType = Jwt.withTokenValue("token").header("alg", "RS256").subject("ana@example.com")
                .expiresAt(Instant.now().plusSeconds(600)).build();

        assertThat(validator.validate(withoutType).hasErrors()).isTrue();
    }

    @Test
    void aRefreshToken_shouldNotPass() {
        assertThat(validator.validate(token().claim("type", "refresh").build()).hasErrors()).isTrue();
    }

    @Test
    void withoutExpiry_shouldNotPass() {
        final Jwt withoutExpiry = Jwt.withTokenValue("token").header("alg", "RS256").subject("ana@example.com")
                .claim("type", "access").build();

        assertThat(validator.validate(withoutExpiry).hasErrors()).isTrue();
    }

    @Test
    void aRevokedToken_shouldNotPass() {
        when(redis.hasKey(anyString())).thenReturn(true);

        assertThat(validator.validate(token().build()).hasErrors()).isTrue();
    }
}
