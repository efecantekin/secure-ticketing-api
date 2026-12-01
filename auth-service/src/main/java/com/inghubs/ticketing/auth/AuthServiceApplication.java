package com.inghubs.ticketing.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Auth-service publishes no domain events, so it scans the shared packages explicitly
 * and leaves the outbox out.
 */
@SpringBootApplication(scanBasePackages = {
        "com.inghubs.ticketing.auth",
        "com.inghubs.ticketing.audit",
        "com.inghubs.ticketing.common",
        "com.inghubs.ticketing.config",
        "com.inghubs.ticketing.ratelimit",
        "com.inghubs.ticketing.security"
})
@EntityScan(basePackages = {"com.inghubs.ticketing.auth", "com.inghubs.ticketing.audit"})
@EnableJpaRepositories(basePackages = {"com.inghubs.ticketing.auth", "com.inghubs.ticketing.audit"})
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
