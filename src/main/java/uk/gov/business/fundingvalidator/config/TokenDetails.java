package uk.gov.business.fundingvalidator.config;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;

/**
 * Who a request's token was for, kept with the request so that {@link RequestLogFilter} can log it.
 *
 * <p>The request log runs before security, and security has forgotten the token by the time the request log
 * writes its line. So {@link TokenDetailsFilter}, inside security, keeps these with the request once the token
 * has been checked. There are none when there was no valid token.
 *
 * @param client the client the token was issued to: its {@code sub} claim
 * @param tokenId the token's own identifier: its {@code jti} claim. Identifies the token without revealing it
 */
record TokenDetails(@Nullable String client, @Nullable String tokenId) {

    private static final String ATTRIBUTE = TokenDetails.class.getName();

    void keepWith(HttpServletRequest request) {
        request.setAttribute(ATTRIBUTE, this);
    }

    static @Nullable TokenDetails of(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof TokenDetails details ? details : null;
    }
}
