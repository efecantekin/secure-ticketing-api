package com.inghubs.ticketing.event;

import com.inghubs.ticketing.security.StatelessJwtSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
public class EventSecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, StatelessJwtSecurity jwtSecurity) throws Exception {
        return jwtSecurity.build(http, auth -> auth
                .requestMatchers(HttpMethod.GET, "/api/events/public").permitAll());
    }
}
