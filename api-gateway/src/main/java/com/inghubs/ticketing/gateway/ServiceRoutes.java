package com.inghubs.ticketing.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Downstream service locations ({@code services.*}).
 *
 * @param auth        auth-service location
 * @param event       event-service location
 * @param reservation reservation-service location
 */
@ConfigurationProperties(prefix = "services")
public record ServiceRoutes(Target auth, Target event, Target reservation) {

    /**
     * A downstream service.
     *
     * @param url base URL, for example {@code http://auth-service:8081}
     */
    public record Target(String url) {}
}
