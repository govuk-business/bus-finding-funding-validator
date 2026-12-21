package uk.gov.business.fundingvalidator.page;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The rules on how an address is written. Where it leads is checked when it is connected to, by
 * {@link PublicAddressResolver}.
 */
final class PageAddress {

    static final int LONGEST = 2048;
    private static final int HTTPS_PORT = 443;

    private PageAddress() {}

    static URI of(String address) throws AddressNotAllowedException {
        return allowed(parse(address));
    }

    /** The address a redirect leads to, which can be written as a part of an address. */
    static URI redirect(URI from, String location) throws AddressNotAllowedException {
        return allowed(from.resolve(parse(location)));
    }

    private static URI parse(String address) throws AddressNotAllowedException {
        if (address.length() > LONGEST) {
            throw new AddressNotAllowedException("The address is too long");
        }
        try {
            // Sites do send redirects with spaces in them, which browsers accept.
            return new URI(address.strip().replace(" ", "%20"));
        } catch (URISyntaxException e) {
            throw new AddressNotAllowedException("The address is not written as an address should be");
        }
    }

    private static URI allowed(URI address) throws AddressNotAllowedException {
        if (!"https".equalsIgnoreCase(address.getScheme())) {
            throw new AddressNotAllowedException("The address is not a secure web address");
        }
        if (address.getHost() == null || address.getRawUserInfo() != null) {
            throw new AddressNotAllowedException("The address has no site name, or has a user name in it");
        }
        // Other ports are for things that are not public pages.
        if (address.getPort() != -1 && address.getPort() != HTTPS_PORT) {
            throw new AddressNotAllowedException("The address has a port number in it");
        }
        // Put back together with nothing that is not needed. The part after "#" is never sent to a site.
        return URI.create("https://" + address.getHost().toLowerCase(Locale.ROOT) + path(address.getRawPath())
                + (address.getRawQuery() == null ? "" : "?" + address.getRawQuery()));
    }

    private static String path(@Nullable String path) {
        return path == null || path.isEmpty() ? "/" : path;
    }
}
