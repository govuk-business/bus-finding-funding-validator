package uk.gov.business.fundingvalidator.page;

import crawlercommons.robots.BaseRobotRules;
import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRules.RobotRulesMode;
import crawlercommons.robots.SimpleRobotRulesParser;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.page.SiteClient.Reply;

/**
 * Reads one page from an outside site. Every address on the way to it is checked, and so are the rules for automated
 * reading of every site it passes through.
 */
public final class PageReader {

    private static final int MOST_REDIRECTS = 5;

    // A site's rules are read as the standard for them says (RFC 9309). It asks for at least the first 500 kibibytes.
    private static final int ROBOTS_BYTES = 500 * 1024;
    // A site that asks for longer between requests than this is not read.
    private static final Duration LONGEST_GAP = Duration.ofSeconds(30);
    private static final int MOST_WARNINGS = 1;
    private static final SimpleRobotRulesParser ROBOTS_PARSER =
            new SimpleRobotRulesParser(LONGEST_GAP.toMillis(), MOST_WARNINGS);

    // How many times larger than the largest page a copy can be, as links are written out in full.
    private static final int COPY_TO_PAGE = 2;

    private static final String ACCEPT_PAGE = "text/html,application/xhtml+xml";
    private static final String ACCEPT_ROBOTS = "text/plain,*/*;q=0.5";

    private final SiteClient site;
    private final PageLimits limits;

    public PageReader(SiteClient site, PageLimits limits) {
        this.site = site;
        this.limits = limits;
    }

    /**
     * Reads a page. A page that cannot be read gives a result that says why.
     *
     * @throws NoSiteContactException if there is no contact address to give to the site
     * @throws FetchStoppedException if the validator is stopping
     */
    public PageReading read(String address) {
        if (!site.hasContact()) {
            throw new NoSiteContactException();
        }
        var attempt = new Attempt(Deadline.in(limits.whole()));
        try {
            return attempt.read(PageAddress.of(address));
        } catch (AddressNotAllowedException e) {
            return noAnswer(FetchOutcome.ADDRESS_NOT_ALLOWED);
        } catch (UnknownHostException e) {
            return noAnswer(FetchOutcome.NOT_FOUND);
        } catch (SocketTimeoutException e) {
            return noAnswer(FetchOutcome.TIMED_OUT);
        } catch (PageTooLargeException e) {
            return attempt.stopped(FetchOutcome.TOO_LARGE);
        } catch (IOException e) {
            return noAnswer(FetchOutcome.SITE_FAILED);
        }
    }

    // A result that no answer from the site led to, so there is no status to give.
    private static PageReading noAnswer(FetchOutcome outcome) {
        return new PageReading(outcome, null, null);
    }

    /** One attempt at a page, which holds what has been learnt on the way. */
    private final class Attempt {

        private final Deadline deadline;
        private final Map<String, BaseRobotRules> rulesOfSites = new HashMap<>();
        // Set by each answer that a result can come from.
        private @Nullable Integer lastStatus;

        Attempt(Deadline deadline) {
            this.deadline = deadline;
        }

        PageReading stopped(FetchOutcome outcome) {
            return new PageReading(outcome, lastStatus, null);
        }

        PageReading read(URI first) throws IOException {
            URI address = first;
            for (int redirects = 0; redirects <= MOST_REDIRECTS; redirects++) {
                BaseRobotRules rules = rules(address);
                if (rules == null) {
                    return stopped(FetchOutcome.SITE_FAILED);
                }
                if (!rules.isAllowed(address.toString())) {
                    return noAnswer(FetchOutcome.FORBIDDEN_BY_SITE);
                }
                Reply reply = get(
                        address,
                        ACCEPT_PAGE,
                        (status, contentType) -> status == 200 && isPage(contentType),
                        limits.bytes(),
                        gap(rules));
                if (!reply.isRedirect()) {
                    return result(address, reply);
                }
                address = PageAddress.redirect(address, String.valueOf(reply.location()));
            }
            return stopped(FetchOutcome.TOO_MANY_REDIRECTS);
        }

        private Reply get(URI address, String accept, SiteClient.Wanted wanted, int mostBytes, Duration gap)
                throws IOException {
            Reply reply = site.get(address, accept, wanted, mostBytes, gap, deadline);
            lastStatus = reply.status();
            return reply;
        }

        // The rules of the site an address is on, or null if the site could not say what they are. It then has to be
        // taken to mean that nothing can be read.
        private @Nullable BaseRobotRules rules(URI address) throws IOException {
            BaseRobotRules known = rulesOfSites.get(address.getHost());
            if (known != null) {
                return known;
            }

            URI robots = address.resolve("/robots.txt");
            Reply reply = getRules(robots);
            for (int redirects = 0; reply.isRedirect() && redirects < MOST_REDIRECTS; redirects++) {
                robots = PageAddress.redirect(robots, String.valueOf(reply.location()));
                try {
                    reply = getRules(robots);
                } catch (AddressNotAllowedException e) {
                    throw e;
                } catch (UnknownHostException e) {
                    // It is the site of the rules that does not exist, not the site of the page.
                    return null;
                }
            }

            // The standard would let us read a site whose rules cannot be reached for redirects. We do not.
            if (reply.status() >= 500 || reply.status() == 429 || reply.isRedirect()) {
                return null;
            }
            // A site with no rules can be read.
            BaseRobotRules rules = reply.status() >= 300
                    ? new SimpleRobotRules(RobotRulesMode.ALLOW_ALL)
                    : ROBOTS_PARSER.parseContent(
                            robots.toString(),
                            reply.body(),
                            "text/plain",
                            List.of(SiteClient.ROBOT_NAME.toLowerCase(Locale.ROOT)));
            rulesOfSites.put(address.getHost(), rules);
            return rules;
        }

        private Reply getRules(URI robots) throws IOException {
            return get(robots, ACCEPT_ROBOTS, (status, _) -> status >= 200 && status < 300, ROBOTS_BYTES, limits.gap());
        }

        private Duration gap(BaseRobotRules rules) {
            Duration asked = Duration.ofMillis(Math.max(0, rules.getCrawlDelay()));
            return asked.compareTo(limits.gap()) > 0 ? asked : limits.gap();
        }

        private PageReading result(URI address, Reply reply) throws IOException {
            FetchOutcome problem = problem(reply);
            if (problem != null) {
                return stopped(problem);
            }
            PageCopy copy =
                    PageCopy.of(reply.body(), charset(reply.contentType()), address, COPY_TO_PAGE * limits.bytes());
            if (copy.text().isBlank()) {
                return stopped(FetchOutcome.NOT_READABLE);
            }
            return new PageReading(
                    FetchOutcome.READ,
                    reply.status(),
                    new PageReading.Page(address.toString(), copy.markup(), copy.fingerprint()));
        }
    }

    private static @Nullable FetchOutcome problem(Reply reply) {
        int status = reply.status();
        if (status == 404 || status == 410) {
            return FetchOutcome.NOT_FOUND;
        }
        if (status >= 400 && status < 500) {
            return FetchOutcome.REFUSED;
        }
        if (status < 200 || status >= 300) {
            return FetchOutcome.SITE_FAILED;
        }
        if (status != 200 || !isPage(reply.contentType())) {
            return FetchOutcome.NOT_READABLE;
        }
        return reply.more() ? FetchOutcome.TOO_LARGE : null;
    }

    private static boolean isPage(@Nullable String contentType) {
        MediaType type = mediaType(contentType);
        return type != null
                && (type.equalsTypeAndSubtype(MediaType.TEXT_HTML)
                        || type.equalsTypeAndSubtype(MediaType.APPLICATION_XHTML_XML));
    }

    // Null if the site does not say, when the page itself usually does.
    private static @Nullable Charset charset(@Nullable String contentType) {
        MediaType type = mediaType(contentType);
        return type == null ? null : type.getCharset();
    }

    private static @Nullable MediaType mediaType(@Nullable String contentType) {
        if (contentType == null) {
            return null;
        }
        try {
            return MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException e) {
            return null;
        }
    }
}
