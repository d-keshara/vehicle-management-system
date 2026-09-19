package com.lankaautocare.api.config;

import com.lankaautocare.api.security.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Autowired
    private JwtAuthenticationFilter jwtAuthFilter;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/auth/**").permitAll()

                        // NEW: Unmask Spring Boot crash reports so they don't show as 403s
                        .requestMatchers("/error").permitAll()

                        // 1. PARTS & INVENTORY
                        .requestMatchers(HttpMethod.GET, "/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "TECHNICIAN", "SERVICE_CENTER_MANAGER", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 2. BOOKINGS & WORKSHOP
                        .requestMatchers(HttpMethod.GET, "/api/bookings", "/api/bookings/**").hasAnyAuthority("SERVICE_CENTER_MANAGER", "SUPER_ADMIN", "CUSTOMER", "TECHNICIAN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/bookings", "/api/bookings/**").hasAnyAuthority("SERVICE_CENTER_MANAGER", "SUPER_ADMIN", "CUSTOMER", "TECHNICIAN")

                        // 3. FINANCIALS
                        .requestMatchers(HttpMethod.GET, "/api/payables", "/api/payables/**", "/api/salary", "/api/salary/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/payables", "/api/payables/**", "/api/salary", "/api/salary/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")

                        // 4. FUEL MODULE
                        .requestMatchers(HttpMethod.GET, "/api/fuel", "/api/fuel/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/fuel", "/api/fuel/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")

                        // 5. CRM & COMPLAINTS
                        .requestMatchers(HttpMethod.GET, "/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "CUSTOMER", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")
                        .requestMatchers("/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "CUSTOMER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")

                        // 6. USER MANAGEMENT
                        .requestMatchers("/api/users", "/api/users/**").hasAnyAuthority("SYSTEM_ADMIN", "SUPER_ADMIN", "EXECUTIVE_OWNER")

                        // --- 7. RETAIL POS ---
                        .requestMatchers(HttpMethod.GET, "/api/pos/history").hasAnyAuthority("INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "EXECUTIVE_OWNER", "SYSTEM_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/pos/checkout").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/pos", "/api/pos/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.asList("http://localhost:3000"));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Cache-Control", "Content-Type"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}