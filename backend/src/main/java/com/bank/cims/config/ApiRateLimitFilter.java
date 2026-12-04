package com.bank.cims.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory sliding-window API rate limiter & brute-force protection filter.
 * - Auth endpoints (/api/auth/login, /api/auth/forgot-password, /api/auth/reset-password): 15 req/min per IP
 * - General API endpoints (/api/**): 300 req/min per IP
 */
@Component
public class ApiRateLimitFilter extends OncePerRequestFilter {

    public static final int AUTH_LIMIT_PER_MINUTE = 15;
    public static final int GLOBAL_LIMIT_PER_MINUTE = 300;
    private static final long WINDOW_MS = 60_000L;

    private static class WindowCounter {
        volatile long windowStartMs;
        final AtomicInteger count = new AtomicInteger(0);

        WindowCounter(long now) {
            this.windowStartMs = now;
        }
    }

    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith("/api/") || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean isAuthEndpoint = uri.startsWith("/api/auth/login")
                || uri.startsWith("/api/auth/forgot-password")
                || uri.startsWith("/api/auth/reset-password");
        int limit = isAuthEndpoint ? AUTH_LIMIT_PER_MINUTE : GLOBAL_LIMIT_PER_MINUTE;

        String clientIp = extractClientIp(request);
        String key = (isAuthEndpoint ? "AUTH:" : "API:") + clientIp;
        long now = System.currentTimeMillis();

        WindowCounter wc = counters.computeIfAbsent(key, k -> new WindowCounter(now));
        int currentCount;
        synchronized (wc) {
            if (now - wc.windowStartMs >= WINDOW_MS) {
                wc.windowStartMs = now;
                wc.count.set(0);
            }
            currentCount = wc.count.incrementAndGet();
        }

        int remaining = Math.max(0, limit - currentCount);
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

        if (currentCount > limit) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.setHeader("Retry-After", "60");
            response.getWriter().write("{\"success\":false,\"error\":\"Rate limit exceeded. Please retry after 60 seconds.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
