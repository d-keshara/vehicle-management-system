package com.lankaautocare.api.security;

import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    // The only endpoints a user who must change their password can call.
    private static final Set<String> PASSWORD_CHANGE_ALLOWED = Set.of("/api/auth/change-password", "/api/auth/me");

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        final String authHeader = request.getHeader("Authorization");

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);

            // An expired token (24 h, or signed before the server restarted) used to fall
            // through as anonymous and get a plain 403, which the browser couldn't tell
            // apart from "your role isn't allowed" - so the user sat on empty pages.
            if (!jwtUtil.validateToken(token)) {
                reject(response, HttpServletResponse.SC_UNAUTHORIZED, "SESSION_EXPIRED");
                return;
            }

            String username = jwtUtil.extractUsername(token);

            if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                // The account is re-read on every request instead of
                // trusting the token alone, so a deactivation or role
                // change takes effect immediately rather than when the
                // 24-hour token expires.
                Optional<UserAccount> account = userAccountRepository.findByUsername(username);
                if (account.isEmpty() || !account.get().isAccountEnabled()) {
                    reject(response, HttpServletResponse.SC_UNAUTHORIZED, "ACCOUNT_DISABLED");
                    return;
                }
                UserAccount user = account.get();

                if (user.isPasswordChangeRequired() && !PASSWORD_CHANGE_ALLOWED.contains(request.getRequestURI())
                        && !"OPTIONS".equalsIgnoreCase(request.getMethod())) {
                    reject(response, HttpServletResponse.SC_FORBIDDEN, "PASSWORD_CHANGE_REQUIRED");
                    return;
                }

                // Role from the database, not the token.
                SimpleGrantedAuthority authority = new SimpleGrantedAuthority(user.getRole());
                UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                        username, null, Collections.singletonList(authority));

                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

                // Approve the user in the global security context
                SecurityContextHolder.getContext().setAuthentication(authToken);
            }
        }

        filterChain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("text/plain");
        response.getWriter().write(code);
    }
}
