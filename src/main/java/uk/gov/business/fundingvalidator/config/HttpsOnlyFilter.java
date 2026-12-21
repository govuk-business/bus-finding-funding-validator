package uk.gov.business.fundingvalidator.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import uk.gov.business.fundingvalidator.dto.Problem;

/**
 * Refuses plain HTTP requests with status 403, when {@code HTTPS_ONLY} is {@code true}.
 *
 * <p>Heroku ends HTTPS at its router and says how the request arrived in the {@code X-Forwarded-Proto}
 * header. A request without that header, such as a health check from a load balancer, is answered.
 *
 * <p>The request is refused, not sent on to HTTPS. A client that sends its token over plain HTTP has already
 * exposed it, and a redirect would hide that mistake. A refusal also uses nothing from the request, so it
 * cannot be made to send anyone to another site.
 */
@Component
@ConditionalOnWebApplication
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class HttpsOnlyFilter extends OncePerRequestFilter {

    public static final String HTTPS_REQUIRED_TITLE = "HTTPS required";
    public static final String HTTPS_REQUIRED_DETAIL =
            "Call the validator with https://. If you sent a token with this "
                    + "request, ask for a new one, because it may have been seen by others";

    private final boolean enabled;
    private final ProblemWriter problemWriter;

    public HttpsOnlyFilter(@Value("${funding-validator.https-only}") boolean enabled, ProblemWriter problemWriter) {
        this.enabled = enabled;
        this.problemWriter = problemWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (enabled && "http".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) {
            problemWriter.write(
                    response, new Problem(HttpStatus.FORBIDDEN, HTTPS_REQUIRED_TITLE, HTTPS_REQUIRED_DETAIL));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
