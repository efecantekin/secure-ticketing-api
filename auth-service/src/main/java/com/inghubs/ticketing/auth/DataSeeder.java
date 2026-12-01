package com.inghubs.ticketing.auth;

import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class DataSeeder implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        createUserIfNotExists("admin@inghubs.com", "Admin123!", Set.of(Role.ADMIN));
        createUserIfNotExists("organizer@inghubs.com", "Organizer123!", Set.of(Role.ORGANIZER));
        createUserIfNotExists("customer@inghubs.com", "Customer123!", Set.of(Role.CUSTOMER));
    }

    private void createUserIfNotExists(String email, String rawPassword, Set<Role> roles) {
        if (!userRepository.existsByEmail(email)) {
            userRepository.save(new User(email, passwordEncoder.encode(rawPassword), roles));
        }
    }
}
