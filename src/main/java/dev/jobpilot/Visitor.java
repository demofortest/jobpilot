package dev.jobpilot;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class Visitor extends OncePerRequestFilter {
    static final String ID = "jobpilot.owner";
    private static final String COOKIE = "jobpilot_visitor";
    private static final Pattern TOKEN = Pattern.compile("[a-f0-9]{32}");
    private final boolean secure;

    Visitor(@Value("${JOBPILOT_SECURE_COOKIE:false}") boolean secure) {
        this.secure = secure;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/") || "/api/config".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String owner = readCookie(request.getCookies());
        if (owner == null) {
            owner = UUID.randomUUID().toString().replace("-", "");
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, owner)
                .httpOnly(true).secure(secure || request.isSecure()).sameSite("Lax")
                .path("/api").maxAge(Duration.ofDays(30)).build().toString());
        }
        request.setAttribute(ID, owner);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        chain.doFilter(request, response);
    }

    private String readCookie(Cookie[] cookies) {
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName()) && TOKEN.matcher(cookie.getValue()).matches()) return cookie.getValue();
        }
        return null;
    }
}
