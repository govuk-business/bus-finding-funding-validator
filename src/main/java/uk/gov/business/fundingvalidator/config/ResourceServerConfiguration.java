package uk.gov.business.fundingvalidator.config;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Problem;

/**
 * Every request needs a valid token, apart from the open paths listed here. Each endpoint then states the
 * role it needs with {@code @PreAuthorize}, and a test fails if one does not.
 */
@Configuration
@ConditionalOnWebApplication
@EnableMethodSecurity
public class ResourceServerConfiguration {

    /** The paths that need no token: the health check, build details, the specification and its documentation. */
    public static final List<String> OPEN_PATHS = List.of(
            "/", "/robots.txt", "/health/**", "/info", "/openapi.json", "/openapi.json/**", "/docs", "/swagger-ui/**");

    // The methods that only read.
    private static final Set<String> READING = Set.of("GET", "HEAD", "OPTIONS");

    /** How our tokens are signed. A token signed any other way is refused. */
    static final JWSAlgorithm TOKEN_ALGORITHM = JWSAlgorithm.RS256;

    private static final String FORBIDDEN_TITLE = "Not allowed";
    private static final String FORBIDDEN_DETAIL = "The token does not have the role this needs";

    private final ProblemWriter problemWriter;

    public ResourceServerConfiguration(ProblemWriter problemWriter) {
        this.problemWriter = problemWriter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, TokenRolesConverter tokenRolesConverter) {
        return http
                // CSRF protection is for a site that a browser signs in to. The browser sends its cookie with
                // every request, so another site can make it send a request the person did not intend. This
                // service has no cookies and no sessions. A client proves who it is with a token that it puts in
                // a header itself, which a browser never does unasked. So there is nothing for the protection
                // to protect. Left on, it would start a session for a caller with no token, and refuse them
                // with status 403 where 401 is right. ResponseHeadersTest checks that no response sets a
                // cookie. If that ever changes, look at this again.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Anything but a read needs the write role, whatever the endpoint says. Checking it here as well
                // means a request is refused before its body is read. It comes first, so that an open path is
                // open only for reading.
                .authorizeHttpRequests(
                        requests -> requests.requestMatchers(request -> !READING.contains(request.getMethod()))
                                .hasRole(Roles.WRITE)
                                .requestMatchers(OPEN_PATHS.toArray(String[]::new))
                                .permitAll()
                                .anyRequest()
                                .authenticated())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(tokenRolesConverter))
                        .authenticationEntryPoint(this::unauthorised)
                        .accessDeniedHandler(this::forbidden))
                .exceptionHandling(handling ->
                        handling.authenticationEntryPoint(this::unauthorised).accessDeniedHandler(this::forbidden))
                // Records which client the token was for, once it has been checked, for the request log.
                .addFilterAfter(new TokenDetailsFilter(), BearerTokenAuthenticationFilter.class)
                .build();
    }

    /**
     * Checks a token's signature against our public keys, then that it has not expired, was issued by us and
     * is for the validator. A token is accepted if any one of the keys matches its signature, with one exception: a
     * token that carries the write role is accepted only from a key that is allowed to carry it. See
     * {@link WriteKeyValidator}.
     *
     * <p>This will change when tokens come from an AWS managed service. Such a service publishes its keys at
     * an address and replaces them from time to time, so the keys will be fetched, not held in a setting. The
     * audience check will need looking at again too: not every service puts an audience in its tokens. The
     * service will also decide which client has which role, and the list of write keys goes.
     */
    @Bean
    public JwtDecoder jwtDecoder(TokenProperties properties) {
        Map<String, RSAPublicKey> publicKeys = properties.rsaPublicKeysByFingerprint();
        List<JWK> keys = publicKeys.values().stream()
                .<JWK>map(key -> new RSAKey.Builder(key).build())
                .toList();

        // Our tokens do not say which key signed them, so each key is tried in turn.
        var processor = new DefaultJWTProcessor<SecurityContext>();
        processor.setJWSKeySelector(
                new JWSVerificationKeySelector<>(TOKEN_ALGORITHM, new ImmutableJWKSet<>(new JWKSet(keys))));
        // The claims are checked by the validators below, as Spring Security's own builder arranges.
        processor.setJWTClaimsSetVerifier((claims, context) -> {});

        var decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(properties.issuer()),
                claimValidator("A token must have an expiry time", jwt -> jwt.getExpiresAt() != null),
                claimValidator("The token is not for the validator", jwt -> isFor(jwt, properties.audience())),
                claimValidator(
                        "A token with the write role must say who it is for and have an identifier",
                        ResourceServerConfiguration::canBeRecorded),
                new WriteKeyValidator(publicKeys, properties.writeKeyFingerprints()))));
        return decoder;
    }

    // Each change is recorded with the client and the token that made it, so a token that can make one must
    // have both.
    private static boolean canBeRecorded(Jwt jwt) {
        return !TokenRolesConverter.roles(jwt).contains(Roles.WRITE)
                || (hasText(jwt.getSubject()) && hasText(jwt.getId()));
    }

    private static boolean hasText(@Nullable String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isFor(Jwt jwt, String audience) {
        return jwt.getAudience() != null && jwt.getAudience().contains(audience);
    }

    private static OAuth2TokenValidator<Jwt> claimValidator(String description, Predicate<Jwt> valid) {
        return jwt -> valid.test(jwt)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", description, null));
    }

    // No token, or one that is not valid: status 401, with the header that says a Bearer token is needed.
    // The header is set here. Spring Security's own would also point clients to a page of details about the
    // validator's token issuer, which there is not one of yet.
    private void unauthorised(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        boolean missing = authorization == null || authorization.isBlank();

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, missing ? "Bearer" : "Bearer error=\"invalid_token\"");
        problemWriter.write(
                response,
                missing
                        ? new Problem(
                                HttpStatus.UNAUTHORIZED,
                                "Token required",
                                "Send your token in the Authorization header, as the word Bearer followed by the token")
                        : new Problem(HttpStatus.UNAUTHORIZED, "Token not recognised"));
    }

    // The token is valid, but does not have the role the endpoint needs.
    private void forbidden(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        problemWriter.write(response, new Problem(HttpStatus.FORBIDDEN, FORBIDDEN_TITLE, FORBIDDEN_DETAIL));
    }
}
