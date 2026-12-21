package uk.gov.business.fundingvalidator.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Records who a request's token was for, for the request log. It runs inside security, straight after the token
 * has been checked, and only reads what security has already decided. See {@link TokenDetails}.
 *
 * <p>Not a {@code @Component}: it is added to the security filters in {@link ResourceServerConfiguration}, and
 * must not also run on its own.
 */
class TokenDetailsFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
            new TokenDetails(token.getToken().getSubject(), token.getToken().getId()).keepWith(request);
        }
        filterChain.doFilter(request, response);
    }
}
