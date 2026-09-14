package com.lankaautocare.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // Disables cross-site request forgery protection for Postman
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll() // Unlocks EVERY endpoint
                );
        return http.build();
    }
}