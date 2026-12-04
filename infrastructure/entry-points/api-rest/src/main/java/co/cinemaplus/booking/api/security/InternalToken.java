package co.cinemaplus.booking.api.security;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Secreto compartido entre servicios. Sin él configurado, las rutas internas rechazan todo. */
record InternalToken(String expected) {
    boolean isIn(HttpServletRequest request) {
        final String received = request.getHeader("X-Internal-Token");
        return !expected.isEmpty() && received != null && MessageDigest.isEqual(
                received.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }
}
