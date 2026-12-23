package com.bank.cims.config;

import com.bank.cims.model.User;
import com.bank.cims.repository.UserRepository;
import com.bank.cims.service.TokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtTokenAuthenticationFilter extends OncePerRequestFilter {

    @Autowired private TokenService tokenService;
    @Autowired private UserRepository userRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && !authHeader.isBlank()) {
            boolean touchSession = !"/api/auth/session/validate".equals(request.getRequestURI());
            TokenService.TokenClaims claims = tokenService.validateAndExtract(authHeader, touchSession);
            request.setAttribute("authenticatedAuthHeader", authHeader);
            if (claims != null) {
                request.setAttribute("authenticatedTokenClaims", claims);
                if ("ONBOARDING_ONLY".equalsIgnoreCase(claims.tokenType)) {
                    request.setAttribute("authenticatedOnboardingSessionId", claims.onboardingSessionId);
                    request.setAttribute("authenticatedOnboardingClaims", claims);
                    UsernamePasswordAuthenticationToken onbToken = new UsernamePasswordAuthenticationToken(
                            claims.username,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_ONBOARDING"))
                    );
                    SecurityContextHolder.getContext().setAuthentication(onbToken);
                } else {
                    String userId = claims.userId != null && !claims.userId.isBlank() ? claims.userId : claims.username;
                    User user = userRepository.findById(userId)
                            .or(() -> userRepository.findByUsername(userId))
                            .orElse(null);
                    request.setAttribute("authenticatedUserLookupDone", Boolean.TRUE);
                    if (user != null) {
                        request.setAttribute("authenticatedLookupUser", user);
                    }
                    if (user != null && user.isActive()) {
                        request.setAttribute("authenticatedUser", user);
                        request.setAttribute("authenticatedUserId", user.getUsername());
                        List<SimpleGrantedAuthority> authorities = com.bank.cims.service.RoleHierarchyService.parseRoles(user.getRole()).stream()
                                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                                .toList();
                        if (authorities.isEmpty()) {
                            String fallback = user.getRole() != null && !user.getRole().isBlank() ? user.getRole().trim() : "USER";
                            authorities = List.of(new SimpleGrantedAuthority("ROLE_" + fallback));
                        }
                        UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                                user.getUsername(),
                                null,
                                authorities
                        );
                        SecurityContextHolder.getContext().setAuthentication(authToken);
                    }
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}

