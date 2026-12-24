package com.lawdesk.security;

import java.io.IOException;
import java.util.Set;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Turns the headers of an administrator's request into {@link AdminOverride} for the thread that serves it (LD-076). The
 * headers of anyone who does not hold the right to manage roles are ignored: the ordinary rules apply to them. A request that
 * changes data without a reason of 10 to 500 characters is refused (400) before anything is done.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
class AdminOverrideFilter extends OncePerRequestFilter {

    static final String MODE = "X-Admin-Mode";
    static final String REASON = "X-Override-Reason";
    private static final Set<String> READING = Set.of("GET", "HEAD", "OPTIONS");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean administrator = authentication != null && authentication.getPrincipal() instanceof ActorPrincipal
                && authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(Permission.ROLE_MANAGE.name()));
        boolean asked = "1".equals(request.getHeader(MODE)) || request.getHeader(REASON) != null;
        if (!administrator || !asked) {
            chain.doFilter(request, response);
            return;
        }
        String reason = request.getHeader(REASON) == null ? null : request.getHeader(REASON).strip();
        if (!READING.contains(request.getMethod())) {
            if (reason == null || reason.length() < 10 || reason.length() > 500) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                response.setContentType("application/problem+json");
                response.getWriter().write("{\"status\":400,\"title\":\"Bad Request\",\"rule\":\"OVERRIDE_REASON_REQUIRED\"}");
                return;
            }
        } else {
            reason = null;
        }
        AdminOverride.begin(((ActorPrincipal) authentication.getPrincipal()).id(), reason);
        try {
            chain.doFilter(request, response);
        } finally {
            AdminOverride.end();
        }
    }
}
