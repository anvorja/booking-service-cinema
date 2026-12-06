package co.cinemaplus.booking.api.security;

import co.cinemaplus.booking.api.ApiSettings;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {
    private static final String[] PUBLIC = {"/api/v1/purchases/pricing", "/api/v1/purchases/quote",
        "/api/v1/purchases/showtimes/**", "/health", "/metrics"};

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ApiSettings settings) throws Exception {
        final InternalToken internalToken = new InternalToken(settings.internalToken());
        final SecurityErrors errors = new SecurityErrors();
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(PUBLIC).permitAll()
                        .requestMatchers("/api/v1/purchases/internal/**")
                        .access((user, context) -> new AuthorizationDecision(internalToken.isIn(context.getRequest())))
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .oauth2ResourceServer(server -> {
                    server.jwt(Customizer.withDefaults()).authenticationEntryPoint(errors).accessDeniedHandler(errors);
                    // Por defecto, si auth no entrega sus claves, Spring relanza el error y responde 500.
                    server.addObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                        @Override
                        public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                            filter.setAuthenticationFailureHandler(errors);
                            return filter;
                        }
                    });
                })
                .build();
    }

    /**
     * Los firma auth-service con RS256 y solo él tiene la clave privada: aquí se validan con la pública, que publica en
     * su JWKS. Spring la guarda en memoria y la vuelve a pedir ante un kid que no conoce (una clave rotada).
     */
    @Bean
    public JwtDecoder jwtDecoder(ApiSettings settings, AccessTokenValidator accessToken) {
        final NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(settings.jwksUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ZERO),
                new JwtIssuerValidator(settings.jwtIssuer()), accessToken));
        return decoder;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(ApiSettings settings) {
        final CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(settings.corsOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
        final UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
