package com.lankaautocare.api.config;

import com.lankaautocare.api.security.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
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
@EnableMethodSecurity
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
                        // /api/auth/all lists every user account (name, email, role) and is NOT
                        // meant to be public — it must be declared before the permitAll() wildcard
                        // below, or that wildcard swallows it and exposes the full user directory
                        // to anyone, unauthenticated. Same class of bug as the pump-handovers issue.
                        .requestMatchers("/api/auth/all").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/error").permitAll()

                        // 1. PARTS & INVENTORY
                        .requestMatchers(HttpMethod.GET, "/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "TECHNICIAN", "SERVICE_CENTER_MANAGER", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 2. BOOKINGS & WORKSHOP
                        .requestMatchers(HttpMethod.GET, "/api/bookings/my-bookings").hasAuthority("CUSTOMER")
                        .requestMatchers("/api/bookings", "/api/bookings/**").authenticated()

                        // 3. FINANCIALS
                        .requestMatchers(HttpMethod.GET, "/api/salary/my-salary", "/api/salary/*/payslip").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/payables", "/api/payables/**", "/api/salary", "/api/salary/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/payables", "/api/payables/**", "/api/salary", "/api/salary/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")

                        // --- 4. FUEL, TANKS & PUMPS (ENTERPRISE ROSTER & ATTENDANT POS) ---
                        // Shift handovers are a Finance concern, not a station-floor concern, so they need
                        // their own, more specific rule declared BEFORE the general /api/pumps/** catch-all
                        // below. Spring Security's authorizeHttpRequests matches top-to-bottom and stops at
                        // the first hit — without this, ACCOUNTS_FINANCE_OFFICER gets a 403 at this layer
                        // before the controller's own @PreAuthorize on /api/pumps/handovers is ever reached.
                        .requestMatchers(HttpMethod.GET, "/api/pumps/handovers").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.PUT, "/api/pumps/handovers/*/approve").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/fuel", "/api/fuel/**", "/api/tanks", "/api/tanks/**", "/api/pumps", "/api/pumps/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_ATTENDANT")
                        .requestMatchers(HttpMethod.POST, "/api/fuel/sell").hasAnyAuthority("FUEL_ATTENDANT", "FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        .requestMatchers("/api/fuel", "/api/fuel/**", "/api/tanks", "/api/tanks/**", "/api/pumps", "/api/pumps/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")

                        // 5. CRM & COMPLAINTS
                        .requestMatchers(HttpMethod.GET, "/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "CUSTOMER", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")
                        .requestMatchers("/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "CUSTOMER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")

                        // 6. USER MANAGEMENT
                        .requestMatchers("/api/users", "/api/users/**").hasAnyAuthority("SYSTEM_ADMIN", "SUPER_ADMIN", "EXECUTIVE_OWNER")

                        // 7. RETAIL POS
                        .requestMatchers(HttpMethod.GET, "/api/pos/history").hasAnyAuthority("INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "EXECUTIVE_OWNER", "SYSTEM_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/pos/checkout").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/pos", "/api/pos/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 8. RMA & RETURNS
                        .requestMatchers(HttpMethod.GET, "/api/rma", "/api/rma/**").hasAnyAuthority("SUPPLIER", "INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.POST, "/api/rma/add").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/process").hasAnyAuthority("SUPPLIER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/settle").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/receive-replacement").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 9. SUPPLY CHAIN & PROCUREMENT
                        .requestMatchers(HttpMethod.GET, "/api/supply", "/api/supply/**").hasAnyAuthority("SUPPLIER", "INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.POST, "/api/supply/order").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/supply/*/dispatch").hasAnyAuthority("SUPPLIER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/supply/*/receive").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 10. CUSTOMER PROFILES
                        .requestMatchers(HttpMethod.GET, "/api/customers/my-profile").hasAuthority("CUSTOMER")
                        .requestMatchers("/api/customers", "/api/customers/**").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")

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