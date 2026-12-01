package com.inghubs.ticketing.common;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Resolves the caller's IP address. The API gateway replaces {@code X-Forwarded-For} with the
 * address it sees, so behind the gateway the header is trustworthy. Services must not be
 * exposed directly to the internet, otherwise the header could be spoofed.
 */
public final class ClientIpResolver {

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private ClientIpResolver() {}

    public static String resolve(HttpServletRequest request) {
        String forwarded = request.getHeader(FORWARDED_FOR);
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
