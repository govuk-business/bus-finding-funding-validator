package uk.gov.business.fundingvalidator.page;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import org.apache.hc.client5.http.DnsResolver;
import org.jspecify.annotations.Nullable;

/**
 * Looks up the network address of a site, and refuses any that is not on the public internet: our own network, the
 * machine itself, and the addresses a cloud provider's own services use.
 *
 * <p>The HTTP client connects to exactly the addresses this gives it, for every request. So the address that is
 * checked is always the one that is used, and a site cannot pass the check and then change where its name leads.
 */
public final class PublicAddressResolver implements DnsResolver {

    // Ranges that are not public sites, from the registers of special-purpose addresses kept by IANA. The first
    // number is the start of the range, and the second is how many of its bits are fixed.
    private static final List<Range> NOT_PUBLIC_V4 = List.of(
            new Range("0.0.0.0", 8),
            new Range("10.0.0.0", 8),
            new Range("100.64.0.0", 10),
            new Range("127.0.0.0", 8),
            new Range("169.254.0.0", 16), // the cloud providers' own services
            new Range("172.16.0.0", 12),
            new Range("192.0.0.0", 24),
            new Range("192.0.2.0", 24),
            new Range("192.88.99.0", 24),
            new Range("192.168.0.0", 16),
            new Range("198.18.0.0", 15),
            new Range("198.51.100.0", 24),
            new Range("203.0.113.0", 24),
            new Range("224.0.0.0", 4),
            new Range("240.0.0.0", 4));

    // Every public address of the newer kind is in this one range, apart from the parts of it below. Some of those
    // hold an address of the older kind inside them, which could be one of our own.
    private static final Range PUBLIC_V6 = new Range("2000::", 3);
    private static final List<Range> NOT_PUBLIC_V6 = List.of(
            new Range("2001::", 23), new Range("2001:db8::", 32), new Range("2002::", 16), new Range("3fff::", 20));

    private final Lookup lookup;

    public PublicAddressResolver() {
        this(InetAddress::getAllByName);
    }

    PublicAddressResolver(Lookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses = lookup.find(host);
        for (InetAddress address : addresses) {
            // One is enough to refuse them all. No honest site has a public address and an inside one.
            if (!isPublic(address)) {
                throw new AddressNotAllowedException("The address does not lead to the public internet");
            }
        }
        return addresses;
    }

    @Override
    public @Nullable String resolveCanonicalHostname(String host) {
        return host;
    }

    static boolean isPublic(InetAddress address) {
        if (address instanceof Inet4Address) {
            return NOT_PUBLIC_V4.stream().noneMatch(range -> range.contains(address));
        }
        return PUBLIC_V6.contains(address) && NOT_PUBLIC_V6.stream().noneMatch(range -> range.contains(address));
    }

    /** Finds the network addresses of a name. */
    @FunctionalInterface
    interface Lookup {
        InetAddress[] find(String host) throws UnknownHostException;
    }

    private record Range(byte[] start, int fixedBits) {

        Range(String start, int fixedBits) {
            this(InetAddress.ofLiteral(start).getAddress(), fixedBits);
        }

        boolean contains(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != start.length) {
                return false;
            }
            for (int bit = 0; bit < fixedBits; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((bytes[bit / 8] & mask) != (start[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}
