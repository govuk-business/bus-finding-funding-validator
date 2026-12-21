package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicAddressResolverTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0.0.0.0",
                "10.0.0.1",
                "10.255.255.255",
                "100.64.0.1",
                "100.127.255.255",
                "127.0.0.1",
                "127.9.9.9",
                "169.254.169.254",
                "172.16.0.1",
                "172.31.255.255",
                "192.0.0.1",
                "192.0.2.1",
                "192.168.1.1",
                "198.18.0.1",
                "198.19.255.255",
                "198.51.100.1",
                "203.0.113.1",
                "224.0.0.1",
                "255.255.255.255",
                "::",
                "::1",
                "::ffff:127.0.0.1",
                "::ffff:10.0.0.1",
                "::127.0.0.1",
                "64:ff9b::a00:1",
                "fc00::1",
                "fd00:ec2::254",
                "fe80::1",
                "ff02::1",
                "2001::1",
                "2001:db8::1",
                "2002:7f00:1::",
                "2002:a00:1::",
                "3fff::1"
            })
    void addressThatIsNotPublicIsRefused(String address) {
        assertThat(PublicAddressResolver.isPublic(InetAddress.ofLiteral(address)))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "1.1.1.1", "9.255.255.255", "11.0.0.0", "100.63.255.255", "100.128.0.0", "151.101.0.144",
                "172.15.255.255", "172.32.0.0", "192.167.255.255", "192.169.0.0", "198.17.255.255", "198.20.0.0",
                "223.255.255.255", "2001:200::1", "2606:4700:4700::1111", "2a04:4e42::144"
            })
    void publicAddressIsAllowed(String address) {
        assertThat(PublicAddressResolver.isPublic(InetAddress.ofLiteral(address)))
                .isTrue();
    }

    @Test
    void siteWithOneInsideAddressAmongPublicOnesIsRefused() {
        var resolver = new PublicAddressResolver(host ->
                Stream.of("1.1.1.1", "192.168.0.1").map(InetAddress::ofLiteral).toArray(InetAddress[]::new));

        assertThatExceptionOfType(AddressNotAllowedException.class).isThrownBy(() -> resolver.resolve("both.example"));
    }

    @Test
    void addressesOfPublicSiteAreGivenAsTheyWereFound() throws UnknownHostException {
        var found = new InetAddress[] {InetAddress.ofLiteral("1.1.1.1"), InetAddress.ofLiteral("2606:4700:4700::1111")};

        assertThat(new PublicAddressResolver(host -> found).resolve("public.example"))
                .containsExactly(found);
    }

    // With the look-up it really uses, which knows other ways of writing the machine's own address.
    @ParameterizedTest
    @ValueSource(strings = {"localhost", "127.0.0.1", "127.1", "2130706433", "[::1]", "[::ffff:127.0.0.1]"})
    void thisMachineIsRefusedHoweverItIsWritten(String host) {
        assertThatExceptionOfType(AddressNotAllowedException.class)
                .isThrownBy(() -> new PublicAddressResolver().resolve(host));
    }
}
