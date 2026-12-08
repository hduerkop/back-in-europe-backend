package io.nw.backineurope.backend;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class RequestSizeFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        if ("POST".equals(request.getMethod()) && "/chat".equals(request.getRequestURI())) {
            long length = request.getContentLengthLong();
            if (length < 0) { response.sendError(411); return; }
            if (length > 16384) { response.sendError(413); return; }
        }
        chain.doFilter(request, response);
    }
}
