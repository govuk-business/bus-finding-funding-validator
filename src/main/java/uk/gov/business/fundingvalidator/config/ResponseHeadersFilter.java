package uk.gov.business.fundingvalidator.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Adds the headers every response has: the validator is not listed in search results, a browser must not guess at
 * what a response is, and nothing can be loaded by a page except on the documentation page.
 *
 * <p>It runs before every filter apart from the request log, so that a request refused by a later filter gets the
 * headers too.
 */
@Component
@ConditionalOnWebApplication
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ResponseHeadersFilter extends OncePerRequestFilter {

    private static final String JSON_POLICY = "default-src 'none'; frame-ancestors 'none'";

    // Swagger UI is served by the validator itself, and sets styles on elements as it draws the page.
    private static final String DOCS_POLICY = String.join(
            "; ",
            "default-src 'none'",
            "script-src 'self'",
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data:",
            "connect-src 'self'",
            "base-uri 'none'",
            "form-action 'none'",
            "frame-ancestors 'none'");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        boolean isDocumentation = request.getRequestURI().startsWith("/swagger-ui/");

        response.setHeader("X-Robots-Tag", "noindex, nofollow");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy", isDocumentation ? DOCS_POLICY : JSON_POLICY);
        filterChain.doFilter(request, response);
    }
}
