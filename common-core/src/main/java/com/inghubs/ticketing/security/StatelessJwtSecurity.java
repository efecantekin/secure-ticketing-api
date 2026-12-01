package com.inghubs.ticketing.security;

import com.inghubs.ticketing.common.ErrorResponseWriter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Builds the stateless JWT filter chain shared by every service. Each service passes only
 * its own public routes; everything else requires authentication.
 * <ul>
 *   <li>No session, no CSRF (bearer tokens are not sent automatically by browsers)</li>
 *   <li>401 JSON body for missing or invalid tokens, 403 JSON body for insufficient roles</li>
 *   <li>OpenAPI docs and actuator health/info are public</li>
 * </ul>
 */
@Configuration
public class StatelessJwtSecurity {

    public static final String[] INFRASTRUCTURE_PATHS = {
            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
            "/actuator/health/**", "/actuator/info"
    };

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ErrorResponseWriter errorResponseWriter;

    public StatelessJwtSecurity(JwtAuthenticationFilter jwtAuthenticationFilter,
                                ErrorResponseWriter errorResponseWriter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.errorResponseWriter = errorResponseWriter;
    }

    public SecurityFilterChain build(
            HttpSecurity http,
            Customizer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry> publicRoutes
    ) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((req, res, e) ->
                        errorResponseWriter.write(req, res, HttpStatus.UNAUTHORIZED, "Authentication is required."))
                .accessDeniedHandler((req, res, e) ->
                        errorResponseWriter.write(req, res, HttpStatus.FORBIDDEN,
                                "You do not have permission to perform this action.")))
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers(INFRASTRUCTURE_PATHS).permitAll();
                publicRoutes.customize(auth);
                auth.anyRequest().authenticated();
            })
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** The JWT filter is a bean, so Boot would also register it globally; keep it inside the security chain only. */
    @Bean
    FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
