package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.security.StatelessJwtSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
public class ReservationSecurityConfig {

    /** Every reservation endpoint requires authentication; there are no public routes. */
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, StatelessJwtSecurity jwtSecurity) throws Exception {
        return jwtSecurity.build(http, auth -> { });
    }
}
