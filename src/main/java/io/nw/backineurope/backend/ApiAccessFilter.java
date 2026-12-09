package io.nw.backineurope.backend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class ApiAccessFilter extends OncePerRequestFilter {
    private final byte[] key;
    private long windowStart;
    private int requests;

    ApiAccessFilter(@Value("${game.api.key:}") String key,
                    @Value("${game.api.required:false}") boolean required) {
        if (required && key.isBlank()) throw new IllegalStateException("Backend API key is required");
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if ("/health".equals(path)) {
            chain.doFilter(request, response);
            return;
        }
        if (key.length > 0 && !allowRequest()) {
            response.sendError(HttpStatus.TOO_MANY_REQUESTS.value());
            return;
        }
        if (key.length > 0) {
            String header = request.getHeader("Authorization");
            if (header == null || !header.startsWith("Bearer ")
                    || !MessageDigest.isEqual(key, header.substring(7).getBytes(StandardCharsets.UTF_8))) {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private synchronized boolean allowRequest() {
        long now = System.currentTimeMillis();
        if (now - windowStart >= 60_000 || now < windowStart) {
            windowStart = now;
            requests = 0;
        }
        return ++requests <= 20;
    }
}
