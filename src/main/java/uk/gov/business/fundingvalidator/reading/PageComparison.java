package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * What differs between two copies of a page that could matter to a business. Menus, the site's own header, footers, the
 * layout, the date the page was last updated or viewed, and how many reviews a provider has do not count.
 *
 * <p>Both copies are read by the code as it is now, so a change to the reading rules is never taken for a change to the
 * page.
 *
 * @param items the data items for which code reads something different. A page can change without any
 * @param removed the lines that are only in the earlier copy, each once. Both are the words of the page, or for a value
 *     that they do not show, what it was read from
 * @param added the lines that are only in the later copy
 */
public record PageComparison(Set<DataItem> items, List<String> removed, List<String> added) {

    /** One copy of the page, with where it came from and when it was fetched. */
    public record Copy(String markup, String address, Instant fetchedAt) {}

    // The most pairs of lines to compare. No real page comes near it. It keeps a hostile one from using up the memory.
    private static final long MOST_PAIRS = 4_000_000;

    private static final int MOST_LINES = 200;
    private static final int LONGEST_LINE = 1_000;

    private static final String DATE_OR_TIME = "(?:[\\d\\s:/.,-]|\\b(?:on|at|am|pm|gmt|bst|ago|st|nd|rd|th|today"
            + "|yesterday|an?|(?:second|minute|hour|day|week|month|year)s?"
            + "|(?:mon|tues?|wed(?:nes)?|thu(?:rs)?|fri|sat(?:ur)?|sun)(?:day)?"
            + "|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?"
            + "|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b|(?<=\\d)(?:st|nd|rd|th|am|pm)\\b)*+";
    private static final String LAST_UPDATED =
            "(?:(?:this )?page (?:was )?)?last (?:updated|reviewed|modified|viewed" + "|checked|changed|edited)";
    private static final Pattern WHEN_LAST_UPDATED = Pattern.compile(LAST_UPDATED + DATE_OR_TIME);
    private static final Pattern LABEL_LAST_UPDATED = Pattern.compile(LAST_UPDATED + "\\s*:?");
    private static final Pattern NOT_LETTER_OR_DIGIT = Pattern.compile("[^\\p{L}\\p{N}£%]+");
    private static final Pattern ONLY_DATE_OR_TIME = Pattern.compile(DATE_OR_TIME);
    // "TrustScore: 4.8 | 1187 Reviews"
    private static final Pattern REVIEWS =
            Pattern.compile("(?:trustscore:? ?\\d(?:\\.\\d)? ?\\|? ?)?\\d[\\d,]* reviews");
    // Neither a date nor a count of reviews is longer. It also keeps the patterns above from long lines.
    private static final int LONGEST_NOISE = 80;

    public boolean hasChanged() {
        return !items.isEmpty() || !removed.isEmpty() || !added.isEmpty();
    }

    /**
     * The same, with only so many lines and so much of each. A page that is written afresh does not need every line to be
     * kept here, as its copy is kept too.
     */
    public PageComparison shortened() {
        return new PageComparison(items, shortened(removed), shortened(added));
    }

    /** Only so many of these lines and so much of each, with a last line that says how many more there are. */
    public static List<String> shortened(List<String> lines) {
        var kept = new ArrayList<String>();
        for (String line : lines.subList(0, Math.min(lines.size(), MOST_LINES))) {
            kept.add(line.length() <= LONGEST_LINE ? line : line.substring(0, LONGEST_LINE) + "…");
        }
        if (lines.size() > MOST_LINES) {
            kept.add("… and more lines: " + (lines.size() - MOST_LINES));
        }
        return kept;
    }

    public static PageComparison between(Copy before, Copy now) {
        // One after the other, so that only one page at a time is held in memory in full.
        PageRead earlier = read(before);
        PageRead later = read(now);
        boolean sameWords = earlier.words().equals(later.words());

        var items = EnumSet.noneOf(DataItem.class);
        var removed = new LinkedHashSet<String>();
        var added = new LinkedHashSet<String>();
        for (DataItem item : DataItem.values()) {
            ItemReading was = earlier.reading().item(item);
            ItemReading is = later.reading().item(item);
            Set<Object> wasValues = values(was);
            Set<Object> isValues = values(is);
            if (wasValues.equals(isValues) || (sameWords && isOnlyLayout(was, is, earlier.words()))) {
                continue;
            }
            items.add(item);
            if (sameWords) {
                removed.addAll(evidence(was));
                added.addAll(evidence(is));
            }
        }
        if (!sameWords) {
            addDifferences(earlier.lines(), later.lines(), removed, added);
        }
        return new PageComparison(items, List.copyOf(removed), List.copyOf(added));
    }

    // With the same words in another layout, code can stop seeing a label, or start to. The page still says the same.
    // It
    // is not so if the value came from something the words do not show, such as a link or the data for machines, or if
    // there are two different values.
    private static boolean isOnlyLayout(ItemReading was, ItemReading is, String words) {
        if (!was.found().isEmpty() && !is.found().isEmpty()) {
            return false;
        }
        String shown = lettersAndDigits(words);
        return Stream.concat(evidence(was).stream(), evidence(is).stream())
                .allMatch(text -> shown.contains(lettersAndDigits(text)));
    }

    private static String lettersAndDigits(String text) {
        return NOT_LETTER_OR_DIGIT.matcher(plain(text)).replaceAll("");
    }

    private record PageRead(SchemeReading reading, List<Line> lines, String words) {}

    private static PageRead read(Copy copy) {
        Document page = Jsoup.parse(copy.markup(), copy.address());
        SchemeReading reading = SchemeReader.read(page, copy.address(), copy.fetchedAt());
        List<Line> lines = lines(page);
        // Where the page breaks its lines is layout.
        return new PageRead(reading, lines, lines.stream().map(Line::plain).collect(Collectors.joining(" ")));
    }

    /** @param plain the words without what makes no difference to a reader, for comparing */
    private record Line(String text, String plain) {}

    // Changes the page, so it is the last thing to be read from it.
    private static List<Line> lines(Document page) {
        // The header of the site is the first on the page. One with a heading introduces the page itself.
        Element header = page.selectFirst("header");
        if (header != null
                && header.closest("main, article, section, aside") == null
                && header.selectFirst("h1, h2, h3, h4, h5, h6") == null) {
            header.remove();
        }
        var lines = new ArrayList<Line>();
        PageLine label = null;
        for (PageLine line : PageLine.of(page)) {
            String plain = plain(line.text());
            boolean isShort = plain.length() <= LONGEST_NOISE;
            boolean isNoise = isShort
                    && (WHEN_LAST_UPDATED.matcher(plain).matches()
                            || REVIEWS.matcher(plain).matches()
                            || (label != null
                                    && isTogether(label, line)
                                    && ONLY_DATE_OR_TIME.matcher(plain).matches()));
            label = isShort && LABEL_LAST_UPDATED.matcher(plain).matches() ? line : null;
            if (!isNoise && label == null) {
                lines.add(new Line(line.text(), plain));
            }
        }
        return lines;
    }

    // In a wider table, what comes after the last label at the top is the first cell of the next row.
    private static boolean isTogether(PageLine label, PageLine line) {
        return label.row() == line.row() && label.list() == line.list();
    }

    private static String plain(String text) {
        return text.replace('’', '\'')
                .replace('‘', '\'')
                .replace('“', '"')
                .replace('”', '"')
                .replace('–', '-')
                .replace('—', '-')
                .toLowerCase(Locale.UK);
    }

    // What could not be read as a value is compared by its words.
    private static Set<Object> values(ItemReading reading) {
        return reading.found().stream()
                .map(found -> switch (found.value()) {
                    case null -> plain(found.evidence().getFirst().text());
                    case Value.Text text -> plain(text.text());
                    case Value value -> value;
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private static List<String> evidence(ItemReading reading) {
        return reading.found().stream()
                .map(ItemReading.Found::evidence)
                .flatMap(Collection::stream)
                .map(Evidence::text)
                .toList();
    }

    // The lines that are left when the longest run of lines that both have, in the same order, is taken out. A line
    // that
    // moves counts as a change, as an amount can be moved from one heading to another.
    private static void addDifferences(List<Line> before, List<Line> now, Set<String> removed, Set<String> added) {
        int start = 0;
        while (start < before.size() && start < now.size() && same(before.get(start), now.get(start))) {
            start++;
        }
        int end = 0;
        while (end < before.size() - start
                && end < now.size() - start
                && same(before.get(before.size() - 1 - end), now.get(now.size() - 1 - end))) {
            end++;
        }
        List<Line> one = before.subList(start, before.size() - end);
        List<Line> other = now.subList(start, now.size() - end);
        if (one.isEmpty() || other.isEmpty() || (one.size() + 1L) * (other.size() + 1L) > MOST_PAIRS) {
            addLinesOnlyIn(one, other, removed);
            addLinesOnlyIn(other, one, added);
            if (!removed.isEmpty() || !added.isEmpty()) {
                return;
            }
            // Lines have only changed places, or are there more often than before.
            one.forEach(line -> removed.add(line.text()));
            other.forEach(line -> added.add(line.text()));
            return;
        }
        int[][] shared = new int[one.size() + 1][other.size() + 1];
        for (int i = one.size() - 1; i >= 0; i--) {
            for (int j = other.size() - 1; j >= 0; j--) {
                shared[i][j] = same(one.get(i), other.get(j))
                        ? shared[i + 1][j + 1] + 1
                        : Math.max(shared[i + 1][j], shared[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        while (i < one.size() || j < other.size()) {
            if (i < one.size() && j < other.size() && same(one.get(i), other.get(j))) {
                i++;
                j++;
            } else if (j == other.size() || (i < one.size() && shared[i + 1][j] >= shared[i][j + 1])) {
                removed.add(one.get(i++).text());
            } else {
                added.add(other.get(j++).text());
            }
        }
    }

    private static void addLinesOnlyIn(List<Line> lines, List<Line> others, Set<String> only) {
        Set<String> known = others.stream().map(Line::plain).collect(Collectors.toSet());
        lines.stream().filter(line -> !known.contains(line.plain())).forEach(line -> only.add(line.text()));
    }

    private static boolean same(Line one, Line other) {
        return one.plain().equals(other.plain());
    }
}
