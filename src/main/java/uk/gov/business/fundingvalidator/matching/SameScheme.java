package uk.gov.business.fundingvalidator.matching;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import uk.gov.business.fundingvalidator.constants.MatchReason;

/**
 * Whether two schemes are likely to be the same one. The rules come from what the North East spike (FF-121) and TPX's
 * prototype learned, and from the cases they got wrong:
 *
 * <ul>
 *   <li>The same page is the strongest sign. Addresses are compared without {@code www.}, a final slash, the
 *       fragment, or the difference between {@code http} and {@code https}. A home page is not used, as it names a
 *       provider rather than a scheme. A port that is not the usual one is kept.
 *   <li>Names are nearly the same when they share most of their words, and most of the words that say which scheme it
 *       is: not words such as "business", "fund" or "north" that many names share. Either name is also tried without
 *       the words in brackets, which are often an acronym or the provider.
 *   <li>The providers are the same when the words of one are all in the other, leaving out words such as "council"
 *       and "ltd".
 *   <li>A name made only of words that many names share, such as "The North East Fund", is the same only as one with
 *       the same words from the same provider.
 * </ul>
 */
public final class SameScheme {

    private static final Set<String> SMALL_WORDS =
            Set.of("a", "an", "and", "by", "for", "in", "of", "on", "the", "to", "with");

    // Words many scheme names share, which say nothing about which scheme it is: parts of the country, and kinds of
    // funding and support.
    private static final Set<String> GENERIC_WORDS = folded(
            "north",
            "south",
            "east",
            "west",
            "northeast",
            "northwest",
            "southeast",
            "southwest",
            "midlands",
            "northern",
            "england",
            "english",
            "scotland",
            "scottish",
            "wales",
            "welsh",
            "ireland",
            "irish",
            "britain",
            "british",
            "uk",
            "national",
            "regional",
            "local",
            "business",
            "fund",
            "funding",
            "grant",
            "loan",
            "scheme",
            "programme",
            "program",
            "support",
            "service",
            "investment",
            "finance");

    // Words in providers' names that say nothing about which provider it is.
    private static final Set<String> ORGANISATION_WORDS =
            folded("ltd", "limited", "plc", "cic", "council", "borough", "city", "county", "metropolitan", "district");

    private static final Pattern NOT_A_LETTER_OR_DIGIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern IN_BRACKETS = Pattern.compile("\\([^)]*\\)");
    private static final Pattern POSSESSIVE = Pattern.compile("['’]s\\b");
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d\\d");

    private SameScheme() {}

    // The words as names' words are compared, so that "wales" is "wale" in both.
    private static Set<String> folded(String... words) {
        return Stream.of(words).map(SameScheme::single).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * What is known of a scheme. Each list can hold more than one, as a draft's pages can say different things.
     *
     * @param addresses its pages, and the page it gives as its own
     */
    public record Listed(List<String> addresses, List<String> names, List<String> providers) {}

    /** @param score how alike the names are, from 0 to 1, to put the closest first. 1 for the same address */
    public record Likeness(MatchReason reason, double score) {}

    /** Why the two may be the same scheme, or empty if they are not likely to be. */
    public static Optional<Likeness> compare(Listed one, Listed other) {
        Set<String> addresses = new HashSet<>();
        one.addresses().forEach(address -> addressKey(address).ifPresent(addresses::add));
        for (String address : other.addresses()) {
            if (addressKey(address).filter(addresses::contains).isPresent()) {
                return Optional.of(new Likeness(MatchReason.SAME_ADDRESS, 1));
            }
        }
        boolean sameProvider = one.providers().stream()
                .anyMatch(provider -> other.providers().stream().anyMatch(o -> sameProvider(provider, o)));
        double best = 0;
        boolean sameGenericName = false;
        for (String name : one.names()) {
            for (String otherName : other.names()) {
                best = Math.max(best, nameScore(name, otherName));
                sameGenericName |= sameGenericName(name, otherName);
            }
        }
        if (best > 0) {
            return Optional.of(new Likeness(
                    sameProvider ? MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME : MatchReason.SIMILAR_NAME, best));
        }
        if (sameProvider && sameGenericName) {
            return Optional.of(new Likeness(MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME, 1));
        }
        return Optional.empty();
    }

    /** An address in one form, or empty if it is a home page or not a web address. A home page names no scheme. */
    static Optional<String> addressKey(String address) {
        // Without its query, which can have a slash in it.
        return pageKey(address).filter(key -> key.split("\\?", 2)[0].contains("/"));
    }

    /** The address of any page in one form, so that two can be compared, or empty if it is not a web address. */
    public static Optional<String> pageKey(String address) {
        URI uri;
        try {
            uri = new URI(address.strip());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (!(scheme.equals("http") || scheme.equals("https")) || host == null) {
            return Optional.empty();
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
        int port = uri.getPort();
        String site = host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "")
                + (port == -1 || port == 80 || port == 443 ? "" : ":" + port);
        String query = uri.getRawQuery() == null || uri.getRawQuery().isEmpty() ? "" : "?" + uri.getRawQuery();
        return Optional.of(site + path.toLowerCase(Locale.ROOT) + query);
    }

    /**
     * How alike two names are, from 0 (not likely to be the same scheme) to 1. Both all of their words and the words
     * that say which scheme it is must be nearly the same. The score counts both, so that a name with the same words
     * comes before one with more.
     */
    static double nameScore(String one, String other) {
        double best = 0;
        for (String a : forms(one)) {
            for (String b : forms(other)) {
                List<String> left = words(a);
                List<String> right = words(b);
                double keyScore = alike(key(left), key(right));
                double allScore = alike(new HashSet<>(left), new HashSet<>(right));
                if (keyScore > 0 && allScore > 0) {
                    best = Math.max(best, (keyScore + allScore) / 2);
                }
            }
        }
        return best;
    }

    // Names with the same words, all of them words that many names share.
    static boolean sameGenericName(String one, String other) {
        for (String a : forms(one)) {
            for (String b : forms(other)) {
                Set<String> left = new HashSet<>(words(a));
                if (!left.isEmpty() && key(words(a)).isEmpty() && left.equals(new HashSet<>(words(b)))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether two providers are likely to be the same: the words of one are all in the other. */
    static boolean sameProvider(String one, String other) {
        Set<String> left = providerWords(one);
        Set<String> right = providerWords(other);
        return !left.isEmpty() && !right.isEmpty() && (left.containsAll(right) || right.containsAll(left));
    }

    // Dice's score if two sets of words are nearly the same, or 0. They must share a word, and have the same words,
    // or most of the same words when both have at least two, or, when the shorter has at least three, 80% of them are
    // in the longer, which is no more than twice as long. The last is for a name with a heading in front, as in
    // "Trees, woodlands and forestry - Woodland Creation Planning Grant".
    private static double alike(Set<String> left, Set<String> right) {
        Set<String> shared = new HashSet<>(left);
        shared.retainAll(right);
        if (shared.isEmpty()) {
            return 0;
        }
        double dice = 2.0 * shared.size() / (left.size() + right.size());
        int shorter = Math.min(left.size(), right.size());
        int longer = Math.max(left.size(), right.size());
        boolean alike = dice == 1
                || (shorter >= 2 && dice >= 0.8)
                || (shorter >= 3 && (double) shared.size() / shorter >= 0.8 && (double) shared.size() / longer >= 0.5);
        return alike ? dice : 0;
    }

    private static List<String> forms(String name) {
        String withoutBrackets = IN_BRACKETS.matcher(name).replaceAll(" ");
        return withoutBrackets.equals(name) ? List.of(name) : List.of(name, withoutBrackets);
    }

    // The words of a name in lower case, without small words or years, and with a plural or a possessive made single,
    // so that "Start Up Loans" and "Start Up Loan" are the same, and so are "Women's Grant" and "Womens Grant".
    private static List<String> words(String name) {
        var words = new ArrayList<String>();
        String lower = POSSESSIVE.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("s");
        for (String word : NOT_A_LETTER_OR_DIGIT.split(lower.replace("&", " and "))) {
            if (!word.isEmpty()
                    && !SMALL_WORDS.contains(word)
                    && !YEAR.matcher(word).matches()) {
                words.add(single(word));
            }
        }
        return words;
    }

    // The words that say which scheme it is.
    private static Set<String> key(List<String> words) {
        Set<String> key = new HashSet<>(words);
        key.removeAll(GENERIC_WORDS);
        return key;
    }

    private static Set<String> providerWords(String provider) {
        Set<String> words = new HashSet<>(words(provider));
        words.removeAll(ORGANISATION_WORDS);
        return words;
    }

    // "Loans" is "loan", "businesses" is "business" and "industries" is "industry". It needs only to treat both names
    // alike.
    private static String single(String word) {
        if (word.endsWith("sses")) {
            return word.substring(0, word.length() - 2);
        }
        if (word.length() > 4 && word.endsWith("ies")) {
            return word.substring(0, word.length() - 3) + "y";
        }
        return word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")
                ? word.substring(0, word.length() - 1)
                : word;
    }
}
