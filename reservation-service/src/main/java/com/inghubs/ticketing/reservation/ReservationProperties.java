package com.inghubs.ticketing.reservation;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Reservation hold settings ({@code app.reservation.*}).
 *
 * @param holdDuration            how long a PENDING reservation holds its seats before it must be confirmed
 * @param expirySweepIntervalMs   how often expired holds are cancelled and their seats announced as released
 */
@ConfigurationProperties(prefix = "app.reservation")
public record ReservationProperties(
        @DefaultValue("PT15M") Duration holdDuration,
        @DefaultValue("30000") long expirySweepIntervalMs
) {

    public ReservationProperties {
        if (holdDuration.isNegative() || holdDuration.isZero()) {
            throw new IllegalArgumentException("app.reservation.hold-duration must be positive");
        }
    }
}
