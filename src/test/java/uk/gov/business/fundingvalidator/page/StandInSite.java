package uk.gov.business.fundingvalidator.page;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;

/**
 * A website on this machine that stands in for outside sites, over a secure connection. It answers for several site
 * names. A page it has not been given is "not found".
 *
 * <p>{@link #client} gives a client that can reach it. Only its own names lead to this machine: every other name goes
 * through the real check that an address is public, with the addresses given in {@link #ELSEWHERE}.
 */
public final class StandInSite implements AutoCloseable {

    public static final String SITE = "funding.example";
    public static final String OTHER_SITE = "other.example";
    public static final String WWW_SITE = "www." + SITE;

    /** Leads to this machine too, but the stand-in's certificate is not for this name. */
    public static final String NOT_ON_CERTIFICATE = "pretender.example";

    /** Names that lead somewhere they should not. None is ever connected to. */
    private static final Map<String, List<String>> ELSEWHERE = Map.of(
            "inside.example", List.of("10.0.0.5"),
            "cloud.example", List.of("169.254.169.254"),
            "both.example", List.of("93.184.215.14", "127.0.0.1"));

    private static final char[] PASSWORD = "for-tests-only".toCharArray();
    private static final SSLContext TLS = tls();

    private final HttpsServer server;
    private final Map<String, HttpHandler> pages = new ConcurrentHashMap<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    /** A request the site was sent. */
    public record Request(String address, long nanoTime, Map<String, List<String>> headers) {}

    public StandInSite() {
        try {
            server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setHttpsConfigurator(new HttpsConfigurator(TLS));
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            String address = "https://" + exchange.getRequestHeaders().getFirst("Host") + exchange.getRequestURI();
            requests.add(new Request(address, System.nanoTime(), Map.copyOf(exchange.getRequestHeaders())));
            pages.getOrDefault(address, answer(404, "text/html", "<p>Not found</p>"))
                    .handle(exchange);
        });
        server.start();
    }

    public SiteClient client(String contact, PageLimits limits) {
        var others = new PublicAddressResolver(StandInSite::elsewhere);
        return new SiteClient(
                contact,
                limits,
                new DnsResolver() {
                    @Override
                    public InetAddress[] resolve(String host) throws UnknownHostException {
                        return Set.of(SITE, WWW_SITE, OTHER_SITE, NOT_ON_CERTIFICATE)
                                        .contains(host)
                                ? new InetAddress[] {InetAddress.getLoopbackAddress()}
                                : others.resolve(host);
                    }

                    @Override
                    public String resolveCanonicalHostname(String host) {
                        return host;
                    }
                },
                host -> port(),
                new DefaultClientTlsStrategy(TLS));
    }

    int port() {
        return server.getAddress().getPort();
    }

    public StandInSite page(String address, String html) {
        return on(address, answer(200, "text/html; charset=utf-8", html));
    }

    public StandInSite redirect(String address, String to) {
        return on(address, exchange -> {
            exchange.getResponseHeaders().set("Location", to);
            answer(302, "text/html", "Moved").handle(exchange);
        });
    }

    public StandInSite on(String address, HttpHandler handler) {
        pages.put(address, handler);
        return this;
    }

    public List<Request> requests() {
        return requests;
    }

    /** The addresses that were asked for, in order. */
    public List<String> asked() {
        return requests.stream().map(Request::address).toList();
    }

    public static HttpHandler answer(int status, String contentType, String body) {
        return exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            send(exchange, bytes);
        };
    }

    private static void send(HttpExchange exchange, byte[] bytes) throws IOException {
        try (exchange) {
            exchange.getResponseBody().write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static InetAddress[] elsewhere(String host) throws UnknownHostException {
        List<String> addresses = ELSEWHERE.get(host);
        if (addresses == null) {
            // An address made of numbers needs no looking up. Any other name does not exist.
            if (!host.matches("[\\d.]+|\\[.*]")) {
                throw new UnknownHostException(host);
            }
            return InetAddress.getAllByName(host);
        }
        return addresses.stream().map(InetAddress::ofLiteral).toArray(InetAddress[]::new);
    }

    // A certificate for the stand-in's names, made by the tool that comes with Java, so that no key is in the
    // repository. The client under test trusts it and no other.
    private static SSLContext tls() {
        try {
            Path folder = Files.createTempDirectory("stand-in-site");
            Path file = folder.resolve("keys.p12");
            var keytool = new ProcessBuilder(
                            Path.of(System.getProperty("java.home"), "bin", "keytool")
                                    .toString(),
                            "-genkeypair",
                            "-alias",
                            "site",
                            "-keyalg",
                            "EC",
                            "-dname",
                            "CN=" + SITE,
                            "-ext",
                            "SAN=dns:" + SITE + ",dns:" + WWW_SITE + ",dns:" + OTHER_SITE,
                            "-validity",
                            "2",
                            "-storetype",
                            "PKCS12",
                            "-keystore",
                            file.toString(),
                            "-storepass",
                            new String(PASSWORD))
                    .redirectErrorStream(true)
                    .start();
            String said = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (keytool.waitFor() != 0) {
                throw new IllegalStateException("Could not make a certificate for the tests: " + said);
            }

            var keys = KeyStore.getInstance(file.toFile(), PASSWORD);
            Files.delete(file);
            Files.delete(folder);
            var trusted = KeyStore.getInstance(KeyStore.getDefaultType());
            trusted.load(null, null);
            trusted.setCertificateEntry("site", keys.getCertificate("site"));

            var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(keys, PASSWORD);
            var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagers.init(trusted);
            var context = SSLContext.getInstance("TLS");
            context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Could not make a certificate for the tests", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
