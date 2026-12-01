package com.inghubs.ticketing.security;

/**
 * JWT claim names and token type values, shared by the issuer (auth-service)
 * and every validator, so the two sides cannot drift apart.
 */
public final class JwtClaimNames {

    public static final String EMAIL = "email";
    public static final String ROLES = "roles";
    public static final String TOKEN_TYPE = "type";

    public static final String ACCESS_TOKEN = "ACCESS";
    public static final String REFRESH_TOKEN = "REFRESH";

    private JwtClaimNames() {}
}
