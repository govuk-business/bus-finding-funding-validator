package uk.gov.business.fundingvalidator.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import org.springframework.web.util.UriUtils;

/**
 * Turns a database address in the form Heroku provides, {@code postgres://user:password@host:port/name},
 * into the separate settings that {@code application.yml} reads.
 *
 * <p>No error from here repeats the address, because it holds the password and errors go to the logs.
 */
public final class DatabaseUrl {

    private static final Set<String> POSTGRES_SCHEMES = Set.of("postgres", "postgresql");
    private static final int USUAL_PORT = 5432;

    private DatabaseUrl() {}

    public static Map<String, String> settings(String databaseUrl) {
        URI uri = parse(databaseUrl);
        require(uri.getScheme() != null && POSTGRES_SCHEMES.contains(uri.getScheme()), "must start with postgres://");
        require(uri.getHost() != null, "has no host");

        String path = uri.getPath() == null ? "" : uri.getPath();
        String name = path.startsWith("/") ? path.substring(1) : path;
        require(!name.isEmpty(), "has no database name");

        // The user name and the password are either side of the first colon.
        String userInfo = uri.getRawUserInfo() == null ? "" : uri.getRawUserInfo();
        String[] parts = userInfo.split(":", 2);

        return Map.of(
                "DATABASE_HOST", uri.getHost(),
                "DATABASE_PORT", String.valueOf(uri.getPort() == -1 ? USUAL_PORT : uri.getPort()),
                "DATABASE_NAME", name,
                "DATABASE_USERNAME", decode(parts[0]),
                "DATABASE_PASSWORD", parts.length > 1 ? decode(parts[1]) : "");
    }

    private static URI parse(String databaseUrl) {
        try {
            return new URI(databaseUrl);
        } catch (URISyntaxException _) {
            // Java's own error repeats the whole address, so it is not passed on.
            throw new IllegalArgumentException("DATABASE_URL is not a valid address");
        }
    }

    private static void require(boolean condition, String problem) {
        if (!condition) {
            throw new IllegalArgumentException("DATABASE_URL " + problem);
        }
    }

    // Decodes as an address is decoded, which leaves a plus sign alone. Java's URLDecoder is for form
    // values, and would turn a plus sign in a password into a space.
    private static String decode(String value) {
        return UriUtils.decode(value, StandardCharsets.UTF_8);
    }
}
