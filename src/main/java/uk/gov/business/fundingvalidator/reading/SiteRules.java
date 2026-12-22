package uk.gov.business.fundingvalidator.reading;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.page.PageCopy;
import uk.gov.business.fundingvalidator.reading.Phrases.End;

/**
 * Rules for the scheme pages of one site, whose layout is known, so that more can be read than the general rules find.
 * What they read is added to what the general rules read, so where the two differ, the value is unclear.
 *
 * <p>To add a site, write a class that implements this, add it to {@link #SITES}, and test it with a made-up page in
 * the shape of the site's own.
 */
interface SiteRules {

    List<SiteRules> SITES = List.of(new GovukFinder(), new FindAGrant(), new NorthEastGrowthHub(), new TeesValley());

    /** Whether the page at this address is one of the site's scheme pages. */
    boolean covers(String host, String path);

    List<Candidate> read(Document page, Instant fetchedAt);

    /** Data items that the site is known to get wrong. Whatever is read for them is marked unclear. */
    default Set<DataItem> oftenWrong() {
        return Set.of();
    }

    /** Whether a value is one the site puts in when it has no real one, such as a date far ahead. It is marked unclear. */
    default boolean isPlaceholder(DataItem item, @Nullable Value value) {
        return false;
    }

    static @Nullable SiteRules forPage(String address) {
        URI uri;
        try {
            uri = URI.create(address);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (uri.getHost() == null || uri.getPath() == null) {
            return null;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.normalize().getPath();
        return SITES.stream()
                .filter(site -> site.covers(host, path))
                .findFirst()
                .orElse(null);
    }

    /**
     * Adds what the site says, read as its data item needs, unless it says nothing. A date or an amount that cannot be
     * read is kept as words.
     *
     * @param certain false if the site is known to say this loosely, so that it needs checking
     */
    static void add(List<Candidate> found, DataItem item, String label, String words, boolean certain) {
        String tidy = PageLine.tidy(words);
        // A link that is not to a web page may be a way of contacting someone, so it is not kept even as evidence.
        boolean link = item == DataItem.URL || item == DataItem.APPLICATION_URL;
        if (tidy.isEmpty() || (link && !PageCopy.isWebLink(tidy))) {
            return;
        }
        Value value = switch (item) {
            case AMOUNT -> Amounts.read(tidy, End.EITHER).orElse(null);
            case CLOSES_ON -> Dates.read(tidy).<Value>map(Value.Day::new).orElse(null);
            default -> SchemeReader.text(item, tidy);
        };
        found.add(new Candidate(item, true, certain && value != null, value, label + ": " + tidy));
    }

    /** The words of a tag, without the label in front of them. */
    static String after(Element tag, String label) {
        String words = PageLine.tidy(tag.text());
        return words.startsWith(label) ? words.substring(label.length()).replaceFirst("^\\s*:?\\s*", "") : words;
    }

    static String label(Element tag) {
        return PageLine.tidy(tag.text()).replaceFirst("\\s*:$", "");
    }
}
