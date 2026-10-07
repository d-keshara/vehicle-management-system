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
import org.springframework.beans.factory.annotation.Value;
import java.util.List;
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
                // Not signed in at all -> 401 (sign in), not 403 (your role isn't allowed).
                // A signed-in user without the right role still gets 403.
                .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, e) -> {
                    response.setStatus(401);
                    response.setContentType("text/plain");
                    response.getWriter().write("LOGIN_REQUIRED");
                }))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // /api/auth/all lists every user account (name, email, role) and is NOT
                        // meant to be public — it must be declared before the permitAll() wildcard
                        // below, or that wildcard swallows it and exposes the full user directory
                        // to anyone, unauthenticated. Same class of bug as the pump-handovers issue.
                        .requestMatchers("/api/auth/all").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        // Signed-in user's own profile / password, and admin-only account
                        // management — all declared before the public /api/auth/** wildcard.
                        .requestMatchers("/api/auth/me", "/api/auth/change-password").authenticated()
                        // Profile pages: your own, or anyone's for administrators and the owner.
                        .requestMatchers("/api/profile/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/profile/*").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.PUT, "/api/auth/*/role", "/api/auth/*/active").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/auth/*").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/error").permitAll()

                        // 1. PARTS & INVENTORY
                        // Finance reads stock value and the movement ledger.
                        .requestMatchers(HttpMethod.GET, "/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "TECHNICIAN", "SERVICE_CENTER_MANAGER", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "ACCOUNTS_FINANCE_OFFICER")
                        .requestMatchers("/api/parts", "/api/parts/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 2. BOOKINGS & WORKSHOP
                        .requestMatchers(HttpMethod.GET, "/api/bookings/my-bookings").hasAuthority("CUSTOMER")
                        .requestMatchers("/api/bookings", "/api/bookings/**").authenticated()
                        // Service packages: everyone signed in can see what's bookable; the
                        // service center manager and admins maintain the catalogue.
                        // The bookable catalogue (name, price, duration) is public so the
                        // home page can show packages and prices to visitors.
                        .requestMatchers(HttpMethod.GET, "/api/service-packages").permitAll()
                        .requestMatchers("/api/service-packages", "/api/service-packages/**").hasAnyAuthority("SERVICE_CENTER_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")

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
                        // Supervisors need the handover list too, to see shifts waiting for a cash count.
                        .requestMatchers(HttpMethod.GET, "/api/pumps/handovers").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.PUT, "/api/pumps/handovers/*/approve", "/api/pumps/handovers/*/reject").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        // The sales ledger, tank levels and dip history are also read by Finance.
                        .requestMatchers(HttpMethod.GET, "/api/tanks", "/api/tanks/dips", "/api/tanks/price-history").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_ATTENDANT", "ACCOUNTS_FINANCE_OFFICER")
                        // Fuel passes: customers hold their own; attendants scan; the supervisor issues and suspends.
                        .requestMatchers("/api/fuel-pass/my").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/fuel-pass/settings").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/fuel-pass/lookup").hasAnyAuthority("FUEL_ATTENDANT", "FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/fuel-pass").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/fuel-pass", "/api/fuel-pass/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        // Fuel receipts: a customer sees only purchases for their own vehicle (checked in FuelSaleService).
                        .requestMatchers(HttpMethod.GET, "/api/fuel/my").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/fuel/*/receipt").hasAnyAuthority("CUSTOMER", "FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_ATTENDANT", "ACCOUNTS_FINANCE_OFFICER")
                        .requestMatchers(HttpMethod.GET, "/api/fuel", "/api/fuel/summary").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_ATTENDANT", "ACCOUNTS_FINANCE_OFFICER")
                        .requestMatchers(HttpMethod.GET, "/api/fuel", "/api/fuel/**", "/api/tanks", "/api/tanks/**", "/api/pumps", "/api/pumps/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_ATTENDANT")
                        .requestMatchers(HttpMethod.POST, "/api/fuel/sell").hasAnyAuthority("FUEL_ATTENDANT", "FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        .requestMatchers("/api/fuel", "/api/fuel/**", "/api/tanks", "/api/tanks/**", "/api/pumps", "/api/pumps/**").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")

                        // 5. CRM & COMPLAINTS
                        // Customers may only submit tickets (and only against their own profile —
                        // enforced in ComplaintController). Reading, assigning, resolving and
                        // deleting tickets is a staff-only concern.
                        .requestMatchers(HttpMethod.POST, "/api/complaints/submit/*").hasAnyAuthority(
                                "CUSTOMER", "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")
                        // A customer's own ticket list and timelines (ownership checked in ComplaintService).
                        .requestMatchers(HttpMethod.GET, "/api/complaints/my").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/complaints/*/events").hasAnyAuthority(
                                "CUSTOMER", "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")
                        .requestMatchers(HttpMethod.GET, "/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")
                        .requestMatchers("/api/complaints", "/api/complaints/**").hasAnyAuthority(
                                "CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN",
                                "ACCOUNTS_FINANCE_OFFICER", "SERVICE_CENTER_MANAGER", "FUEL_STATION_SUPERVISOR")

                        // 5b. STAFF ROSTER — never customers or suppliers. Per-role and
                        // own-shift rules are enforced in StaffShiftController.
                        .requestMatchers("/api/roster", "/api/roster/**").hasAnyAuthority(
                                "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "SERVICE_CENTER_MANAGER",
                                "TECHNICIAN", "FUEL_ATTENDANT", "FUEL_STATION_SUPERVISOR",
                                "ACCOUNTS_FINANCE_OFFICER", "INVENTORY_MANAGER", "CUSTOMER_RELATIONS_OFFICER")

                        // 5c. AUDIT LOG — previously fell through to anyRequest().authenticated(),
                        // which let any signed-in user read or purge it.
                        .requestMatchers(HttpMethod.DELETE, "/api/audit/purge").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/api/audit", "/api/audit/**").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")

                        // 6. USER MANAGEMENT
                        .requestMatchers("/api/users", "/api/users/**").hasAnyAuthority("SYSTEM_ADMIN", "SUPER_ADMIN", "EXECUTIVE_OWNER")

                        // 7. RETAIL POS
                        .requestMatchers(HttpMethod.GET, "/api/pos/history").hasAnyAuthority("INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "EXECUTIVE_OWNER", "SYSTEM_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/pos/checkout").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/api/pos", "/api/pos/**").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 11. ANALYTICS
                        .requestMatchers(HttpMethod.GET, "/api/analytics/executive-summary").hasAnyAuthority("EXECUTIVE_OWNER", "SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/api/analytics/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "EXECUTIVE_OWNER")

                        // 8. RMA & RETURNS
                        .requestMatchers(HttpMethod.GET, "/api/rma", "/api/rma/**").hasAnyAuthority("SUPPLIER", "INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.POST, "/api/rma/add").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/process").hasAnyAuthority("SUPPLIER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/settle").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/rma/*/receive-replacement").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 9. SUPPLY CHAIN & PROCUREMENT
                        // FUEL_STATION_SUPERVISOR added: /api/supply/suppliers is a shared
                        // endpoint — both parts and fuel procurement need the same supplier
                        // directory, since suppliers aren't scoped to a category yet.
                        .requestMatchers(HttpMethod.GET, "/api/supply", "/api/supply/**").hasAnyAuthority("SUPPLIER", "INVENTORY_MANAGER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.POST, "/api/supply/order").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/supply/*/dispatch").hasAnyAuthority("SUPPLIER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/supply/*/receive").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/supply/*/cancel").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 9b. FUEL SUPPLY CHAIN — same lifecycle as spare parts above,
                        // scoped to the fuel-station roles instead of inventory.
                        .requestMatchers(HttpMethod.GET, "/api/fuel-deliveries", "/api/fuel-deliveries/**").hasAnyAuthority("SUPPLIER", "FUEL_STATION_SUPERVISOR", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.POST, "/api/fuel-deliveries/order").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/fuel-deliveries/*/dispatch").hasAnyAuthority("SUPPLIER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/fuel-deliveries/*/receive").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/fuel-deliveries/*/cancel").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPPLIER", "SUPER_ADMIN")

                        // 9c. SUPPLIER MASTER — Finance owns supplier records; ordering roles
                        // only read the slim /options list; a supplier reads only its own company.
                        .requestMatchers(HttpMethod.GET, "/api/suppliers/me", "/api/suppliers/me/**").hasAuthority("SUPPLIER")
                        .requestMatchers(HttpMethod.GET, "/api/suppliers/options").hasAnyAuthority("INVENTORY_MANAGER", "FUEL_STATION_SUPERVISOR", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        // Onboarding managers (fuel supervisor / inventory manager) work here too;
                        // per-category rules are enforced in SupplierService.
                        .requestMatchers("/api/suppliers", "/api/suppliers/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "FUEL_STATION_SUPERVISOR", "INVENTORY_MANAGER")

                        // 9d. CUSTOMER BILLING — a customer sees/pays only their own bills
                        // (ownership checked in InvoiceService); finance collects payments.
                        .requestMatchers(HttpMethod.GET, "/api/invoices/my").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.POST, "/api/invoices/*/checkout").hasAuthority("CUSTOMER")
                        // Payment gateway sessions: only the customer who opened the checkout (checked in PaymentGatewayService).
                        .requestMatchers("/api/gateway/**").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.POST, "/api/invoices/*/payments").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/invoices", "/api/invoices/**").hasAnyAuthority(
                                "CUSTOMER", "ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
                                "SERVICE_CENTER_MANAGER", "INVENTORY_MANAGER", "CUSTOMER_RELATIONS_OFFICER")
                        .requestMatchers("/api/invoices", "/api/invoices/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")

                        // 9f. WARRANTY CLAIMS — finance and the inventory manager handle them.
                        .requestMatchers(HttpMethod.GET, "/api/warranty/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/warranty/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "INVENTORY_MANAGER", "SUPER_ADMIN")

                        // 9e. FINANCE CONTROLS — expense log, day-close reconciliation, risk alerts.
                        .requestMatchers(HttpMethod.GET, "/api/expenses", "/api/expenses/**", "/api/finance/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/expenses", "/api/expenses/**", "/api/finance/**").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN")

                        // 9h. INSIGHTS — stock run-out forecasts and attendant patterns, each for the people who act on it.
                        .requestMatchers(HttpMethod.GET, "/api/insights/parts-forecast").hasAnyAuthority("INVENTORY_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.GET, "/api/insights/fuel-forecast").hasAnyAuthority("FUEL_STATION_SUPERVISOR", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.GET, "/api/insights/attendants", "/api/insights/attendants/*/evidence").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers(HttpMethod.GET, "/api/insights/daily-brief").hasAnyAuthority("ACCOUNTS_FINANCE_OFFICER", "EXECUTIVE_OWNER", "SUPER_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/api/insights/**").denyAll()

                        // 9g. AI — status of the local AI features, for the admins and the owner.
                        .requestMatchers("/api/ai/**").hasAnyAuthority("SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")

                        // 10. CUSTOMER PROFILES
                        // 10b. LOYALTY & MEMBERSHIP — CRM staff manage, owner reads, a customer sees own ledger.
                        .requestMatchers(HttpMethod.GET, "/api/loyalty/my-transactions").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/loyalty/settings").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/loyalty/settings").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/loyalty/**").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/loyalty/**").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN")

                        // Customers read, create and update only their own profile.
                        .requestMatchers("/api/customers/my-profile").hasAuthority("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/customers", "/api/customers/**").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER")
                        .requestMatchers("/api/customers", "/api/customers/**").hasAnyAuthority("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN")

                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    // Sites allowed to call this API from a browser.
    @Value("${autocare.cors.allowed-origins:http://localhost:3000,https://*.trycloudflare.com}")
    private List<String> allowedOrigins;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        // Patterns, so a temporary tunnel link (a new subdomain each time) is covered.
        configuration.setAllowedOriginPatterns(allowedOrigins);
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Cache-Control", "Content-Type"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}