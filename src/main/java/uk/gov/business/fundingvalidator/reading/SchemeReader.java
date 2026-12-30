package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.page.PageCopy;
import uk.gov.business.fundingvalidator.reading.Phrases.Label;

/**
 * Reads a scheme's details from the copy of any funding page, by code. It gives a value only where the page labels it
 * or marks it up, and says so where it is not certain. The same copy always gives the same result.
 */
public final class SchemeReader {

    private static final int LONGEST_TEXT = 300;
    private static final int LONGEST_PROVIDER = 100;
    // As long as a link the copy of a page keeps.
    private static final int LONGEST_ADDRESS = 2_048;
    private static final int LONGEST_SUMMARY = 1_000;
    private static final int LONGEST_EVIDENCE = 500;
    private static final int LONGEST_PART = 20_000;
    // No real page has as many as these. They keep what is read from a hostile one to a size that can be stored.
    private static final int MOST_PARTS = 50;
    private static final int MOST_FOUND = 10;
    // How far below a label to look for its value.
    private static final int MOST_LINES = 20;

    // What sites put between the name of a page and their own name.
    private static final Pattern TITLE_BREAK = Pattern.compile("\\s+[|–—·»:-]+\\s+|\\s*\\|\\s*");
    // "Delivered by one organisation and funded by another." says who the provider is, but is not its name.
    private static final Pattern NOT_NAME =
            Pattern.compile("\\b(?:is|are|by)\\b|(?<!\\b(?:ltd|inc|co|plc))\\.$", Pattern.CASE_INSENSITIVE);
    private static final Pattern OWN_LABEL = Pattern.compile("[^\\d:]{2,60}:");
    // A line that says more about the one before it, though it has a label of its own.
    private static final Pattern MORE_ABOUT_IT =
            Pattern.compile("\\b(?:round|stage|phase|window|then|note|important|update)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LABEL_BREAK = Pattern.compile(":|\\s[–—-]\\s");

    private final Document page;
    private final List<PageLine> lines;
    private final String address;
    private final Instant fetchedAt;
    private final @Nullable SiteRules site;
    private final List<Candidate> candidates = new ArrayList<>();

    private SchemeReader(Document page, String address, Instant fetchedAt) {
        this.page = page;
        this.lines = PageLine.of(page);
        this.address = address;
        this.fetchedAt = fetchedAt;
        this.site = SiteRules.forPage(address);
    }

    /**
     * @param copy the copy of the page that was kept
     * @param address where the page came from
     * @param fetchedAt when it was fetched
     */
    public static SchemeReading read(String copy, String address, Instant fetchedAt) {
        return read(Jsoup.parse(copy, address), address, fetchedAt);
    }

    /** For a copy that is read for more than one thing, so that it is not held in memory twice. */
    static SchemeReading read(Document page, String address, Instant fetchedAt) {
        return new SchemeReader(page, address, fetchedAt).read();
    }

    private SchemeReading read() {
        candidates.addAll(MachineData.read(page));
        readName();
        readSummary();
        // The sites with rules of their own all tell people about other organisations' schemes.
        if (site == null) {
            readSiteName();
        } else {
            candidates.addAll(site.read(page, fetchedAt));
        }
        for (int i = 0; i < lines.size(); i++) {
            readLabel(i);
        }
        List<PagePart> parts = parts();

        var byItem = new EnumMap<DataItem, List<Candidate>>(DataItem.class);
        for (Candidate candidate : candidates) {
            byItem.computeIfAbsent(candidate.item(), _ -> new ArrayList<>()).add(candidate);
        }
        var items = new EnumMap<DataItem, ItemReading>(DataItem.class);
        for (DataItem item : DataItem.values()) {
            items.put(item, weighUp(item, byItem.getOrDefault(item, List.of()), parts));
        }
        return new SchemeReading(Collections.unmodifiableMap(items), List.copyOf(parts));
    }

    private void readName() {
        List<String> headings = lines.stream()
                .filter(line -> line.level() == 1)
                .map(PageLine::text)
                .distinct()
                .toList();
        String title = PageLine.tidy(page.title());
        if (headings.isEmpty()) {
            if (!title.isEmpty()) {
                // The name of the site is often in the title too, and there is no telling which part is which.
                addName(title, !TITLE_BREAK.matcher(title).find());
            }
            return;
        }
        for (String heading : headings) {
            // A scheme can have a page for each thing it says, such as one headed "Who can apply".
            boolean isName = Phrases.label(heading) == null && !isAboutApplying(heading);
            boolean agrees = (title.isEmpty() || agree(heading, title)) && !heading.equalsIgnoreCase(siteName());
            addName(heading, isName && agrees);
            if (!isName || !agrees) {
                addName(title, false);
            }
        }
    }

    private void addName(String name, boolean sure) {
        if (!name.isEmpty()) {
            candidates.add(new Candidate(DataItem.NAME, sure, text(DataItem.NAME, name), name));
        }
    }

    private static boolean agree(String heading, String title) {
        if (heading.length() > LONGEST_TEXT || title.length() > LONGEST_TEXT) {
            return false;
        }
        // The name of the page is nearly always first in the title. What comes after it is often the name of the site.
        String name = Phrases.plain(heading);
        String first = Phrases.plain(TITLE_BREAK.split(title, 2)[0]);
        return !name.isEmpty() && !first.isEmpty() && (first.contains(name) || name.contains(first));
    }

    private void readSummary() {
        for (String description : List.of("meta[name=description]", "meta[property=og:description]")) {
            String summary = content(description);
            if (!summary.isEmpty()) {
                boolean cutShort = summary.endsWith("...") || summary.endsWith("…");
                candidates.add(new Candidate(DataItem.SUMMARY, !cutShort, text(DataItem.SUMMARY, summary), summary));
                return;
            }
        }
    }

    // Many sites tell people about other organisations' schemes, so this is not certain to be the provider.
    private void readSiteName() {
        String site = siteName();
        if (!site.isEmpty()) {
            candidates.add(new Candidate(DataItem.PROVIDER, false, text(DataItem.PROVIDER, site), site));
        }
    }

    private String siteName() {
        return content("meta[property=og:site_name]");
    }

    private String content(String tag) {
        Element found = page.selectFirst(tag);
        return found == null ? "" : PageLine.tidy(found.attr("content"));
    }

    private void readLabel(int i) {
        PageLine line = lines.get(i);
        String text = line.text();

        Label whole = Phrases.label(text);
        if (whole != null) {
            List<PageLine> below = below(i, whole);
            boolean plain = line.level() == PageLine.NOT_HEADING && !isLabelOfRow(i);
            if (!below.isEmpty()) {
                add(whole, below, text, plain, !couldBeTopOfTable(i));
            }
            return;
        }
        // The label and the value are on one line.
        var end = LABEL_BREAK.matcher(text);
        if (end.find()) {
            Label label = Phrases.label(text.substring(0, end.start()));
            if (label != null) {
                addWithRest(label, text.substring(end.end()), i, false, true);
                return;
            }
        }
        Label start = Phrases.label(line.start());
        String after = text.substring(Math.min(line.start().length(), text.length()));
        if (start != null && !after.isEmpty() && !Character.isLetterOrDigit(after.charAt(0))) {
            // "Fees may apply", with the first word in bold, does not say what the fees are.
            addWithRest(start, after, i, !line.startIsBold(), isDateOrAmount(start));
        }
    }

    /** For a value that is on the same line as its label, and could go on to the next. */
    private void addWithRest(Label label, String words, int i, boolean plain, boolean certain) {
        List<PageLine> rest = goingOn(i, false);
        String text = lines.get(i).text() + (rest.isEmpty() ? "" : " " + joined(rest, " "));
        add(label, words, lines.get(i), rest, text, plain, certain);
    }

    private void add(Label label, List<PageLine> values, String heading, boolean plain, boolean certain) {
        PageLine first = values.getFirst();
        String text = heading + (heading.endsWith(":") ? " " : ": ") + joined(values, " ");
        add(label, first.text(), first, values.subList(1, values.size()), text, plain, certain);
    }

    /**
     * @param rest the lines after the first that are about the same thing
     * @param plain nothing but the words shows that it is a label, so they could be part of a sentence or a menu. It is
     *     then used only if it is followed by a date or an amount
     * @param certain whether the words are sure to be the value of the label
     */
    private void add(
            Label label,
            String words,
            PageLine line,
            List<PageLine> rest,
            String text,
            boolean plain,
            boolean certain) {
        String value = PageLine.tidy(words);
        if (value.isEmpty()) {
            return;
        }
        boolean more = rest.stream().anyMatch(next -> couldChange(label.item(), next.text()));
        Value first = value(label, value, line);
        if (plain && (first == null || !isDateOrAmount(label))) {
            return;
        }
        Value read = more ? null : first;
        // Longer words about who can apply are kept as a part of the page to read.
        if (read != null || label.item() != DataItem.WHO_CAN_APPLY) {
            // A line after a date or an amount can change it: "This round has been extended by two weeks".
            boolean alone = rest.isEmpty() || !isDateOrAmount(label);
            candidates.add(new Candidate(label.item(), label.sure(), certain && alone && read != null, read, text));
        }
    }

    private static boolean isDateOrAmount(Label label) {
        return label.item() == DataItem.CLOSES_ON || label.item() == DataItem.AMOUNT;
    }

    // Whether a further line below a label could change what the first one says.
    private static boolean couldChange(DataItem item, String line) {
        return switch (item) {
            case CLOSES_ON -> Dates.mentions(line);
            case AMOUNT -> line.contains("£");
            // How to get in touch, which often follows the name of a provider.
            default -> !PageCopy.hasRemoved(line);
        };
    }

    private static @Nullable Value value(Label label, String words, PageLine line) {
        return switch (label.item()) {
            case CLOSES_ON -> {
                LocalDate date = Dates.read(words).orElseGet(() -> line.dateFromTime(words));
                yield date == null ? null : new Value.Day(date);
            }
            case AMOUNT -> Amounts.read(words, label.end()).orElse(null);
            default -> text(label.item(), words);
        };
    }

    /** Null if the words are too long to be a value, lead into something else, or had a person's details in them. */
    static Value.@Nullable Text text(DataItem item, String words) {
        int longest = switch (item) {
            // A site's own words for one of these can be a long list.
            case SUMMARY, SECTORS, PURPOSES, BUSINESS_STAGES, LEGAL_STRUCTURES, SPEND_TYPES, ELIGIBILITY ->
                LONGEST_SUMMARY;
            case PROVIDER -> LONGEST_PROVIDER;
            case URL, APPLICATION_URL -> LONGEST_ADDRESS;
            default -> LONGEST_TEXT;
        };
        return words.isBlank()
                        || words.length() > longest
                        || ((item == DataItem.URL || item == DataItem.APPLICATION_URL) && !PageCopy.isWebLink(words))
                        || (item == DataItem.PROVIDER && NOT_NAME.matcher(words).find())
                        || words.endsWith(":")
                        || PageCopy.hasRemoved(words)
                ? null
                : new Value.Text(words);
    }

    /** The lines that a label is about, where it has a line to itself. */
    private List<PageLine> below(int i, Label label) {
        PageLine line = lines.get(i);
        if (isLabelOfRow(i)) {
            return upTo(i, next -> next.row() != line.row());
        }
        if (line.level() == PageLine.TERM) {
            return upTo(i, next -> next.level() == PageLine.TERM || next.list() != line.list());
        }
        if (line.level() < PageLine.TERM) {
            return upTo(i, next -> isSomethingElse(next, line, label, next == lines.get(i + 1)));
        }
        if (i + 1 == lines.size()) {
            return List.of();
        }
        PageLine next = lines.get(i + 1);
        if (isAnotherSubject(next)
                || isInAnotherCell(next, line)
                || (next.isHeading() && next.level() != PageLine.IN_BOLD)) {
            return List.of();
        }
        var below = new ArrayList<PageLine>(List.of(next));
        below.addAll(goingOn(i + 1, true));
        return below;
    }

    /** Whether a line below a heading that is a label starts something else. */
    private static boolean isSomethingElse(PageLine next, PageLine heading, Label label, boolean isFirst) {
        boolean underTag = heading.level() < PageLine.IN_BOLD;
        if (isAnotherSubject(next) || (next.level() < PageLine.IN_BOLD && next.level() <= heading.level())) {
            return true;
        }
        if (next.level() > PageLine.TERM) {
            return false;
        }
        // It looks like a heading. It could also be the value in bold, or a heading for each round.
        if (isFirst) {
            return !isDateOrAmount(label) && !(underTag && next.level() == PageLine.IN_BOLD);
        }
        return !isDateOrAmount(label) || !(underTag || couldChange(label.item(), next.text()));
    }

    private static boolean isAnotherSubject(PageLine line) {
        return Phrases.label(line.text()) != null
                || (line.isHeading() && !Phrases.mayAnswer(line.text()).isEmpty());
    }

    /**
     * The lines after this one in the same paragraph that say more about it, and do not start with their own label.
     *
     * @param inList whether to go on to the next items of a list, where the label is above the list
     */
    private List<PageLine> goingOn(int i, boolean inList) {
        PageLine line = lines.get(i);
        return upTo(
                i,
                next -> !(next.block() == line.block() || (inList && isInSameList(next, line)))
                        || isAnotherSubject(next)
                        || hasOwnLabel(next));
    }

    private static boolean hasOwnLabel(PageLine line) {
        var label = OWN_LABEL.matcher(line.text());
        return label.lookingAt() && !MORE_ABOUT_IT.matcher(label.group()).find();
    }

    private static boolean isInSameList(PageLine one, PageLine other) {
        Element list = listAround(one);
        return list != null && list == listAround(other);
    }

    private static @Nullable Element listAround(PageLine line) {
        Element item = line.block();
        // The words of an item can be in a paragraph of their own.
        if (item != null && !item.nameIs("li")) {
            item = item.parent();
        }
        return item != null && item.nameIs("li") ? item.parent() : null;
    }

    private interface Ending {
        boolean isAt(PageLine line);
    }

    private List<PageLine> upTo(int i, Ending ending) {
        boolean ofRow = isLabelOfRow(i);
        Element details = lines.get(i).details();
        int end = i + 1;
        while (end < lines.size()
                && end <= i + MOST_LINES
                && !ending.isAt(lines.get(end))
                && (details == null || lines.get(end).details() == details)
                && (ofRow || !isInAnotherCell(lines.get(end), lines.get(i)))) {
            end++;
        }
        return lines.subList(i + 1, end);
    }

    // A table below a heading can be about it, but a heading in a table is only about what is in the same cell.
    private static boolean isInAnotherCell(PageLine line, PageLine heading) {
        return heading.cell() != null && line.cell() != heading.cell();
    }

    /** Whether it is the first of two cells in a row of a table, by itself. In a wider table, labels are at the top. */
    private boolean isLabelOfRow(int i) {
        PageLine line = lines.get(i);
        Element row = line.row();
        return row != null
                && line.cell() != null
                && row.childrenSize() == 2
                && row.child(0) == line.cell()
                && !(row.child(0).nameIs("th") && row.child(1).nameIs("th"))
                && !(row.parent() instanceof Element parent && parent.nameIs("thead"))
                && (i == 0 || lines.get(i - 1).cell() != line.cell())
                && i + 1 < lines.size()
                && lines.get(i + 1).cell() == row.child(1);
    }

    /** Whether a row of two plain cells could be the top of two columns: "Provider" beside "Notes". */
    private boolean couldBeTopOfTable(int i) {
        Element row = lines.get(i).row();
        return isLabelOfRow(i)
                && row != null
                && !row.child(0).nameIs("th")
                && row.previousElementSibling() == null
                && row.nextElementSibling() != null;
    }

    private List<PagePart> parts() {
        var parts = new ArrayList<PagePart>();
        for (int i = 0; i < lines.size() && parts.size() < MOST_PARTS; i++) {
            PageLine line = lines.get(i);
            String heading = line.text();
            String words;
            if (isLabelOfRow(i)) {
                int end = i + 1;
                while (end < lines.size() && lines.get(end).row() == line.row()) {
                    end++;
                }
                words = joined(lines.subList(i + 1, end), "\n");
            } else if (line.isHeading()) {
                words = Phrases.mayAnswer(heading).isEmpty() ? "" : joined(underHeading(i), "\n");
            } else {
                // "Eligibility: small businesses"
                int colon = heading.indexOf(':');
                words = colon < 0 ? "" : heading.substring(colon + 1).strip();
                heading = colon < 0 ? heading : heading.substring(0, colon);
                List<PageLine> rest = words.isEmpty() ? List.of() : goingOn(i, false);
                words = rest.isEmpty() ? words : words + "\n" + joined(rest, "\n");
            }
            Set<DataItem> mayAnswer = words.isEmpty() ? Set.of() : Phrases.mayAnswer(heading);
            // "Creative Industries Fund" is the name of a scheme, and not a heading for a part of the page.
            boolean isName = line.level() == 1 && !isAboutApplying(heading);
            if (!mayAnswer.isEmpty() && !isName) {
                parts.add(new PagePart(heading, mayAnswer, evidence(shortened(words, LONGEST_PART))));
            }
        }
        return parts;
    }

    private static boolean isAboutApplying(String heading) {
        Set<DataItem> mayAnswer = Phrases.mayAnswer(heading);
        return mayAnswer.contains(DataItem.ELIGIBILITY) || mayAnswer.contains(DataItem.PURPOSES);
    }

    private List<PageLine> underHeading(int i) {
        PageLine line = lines.get(i);
        int end = i + 1;
        while (end < lines.size()
                && lines.get(end).level() > line.level()
                && !isInAnotherCell(lines.get(end), line)
                && (line.level() != PageLine.TERM || lines.get(end).list() == line.list())
                && (line.details() == null || lines.get(end).details() == line.details())) {
            end++;
        }
        return lines.subList(i + 1, end);
    }

    private ItemReading weighUp(DataItem item, List<Candidate> all, List<PagePart> parts) {
        if (item.needsJudgement()) {
            // Only a site's own words, from its rules. The general rules never read these.
            return new ItemReading(Mark.FOR_PERSON_TO_DECIDE, found(all, false));
        }
        if (all.isEmpty()) {
            boolean toRead = parts.stream().anyMatch(part -> part.mayAnswer().contains(item));
            return new ItemReading(toRead ? Mark.FOR_PERSON_TO_DECIDE : Mark.PAGE_DOES_NOT_SAY, List.of());
        }
        boolean sure = all.stream().anyMatch(Candidate::sure);
        List<Candidate> used =
                all.stream().filter(candidate -> candidate.sure() == sure).toList();
        List<ItemReading.Found> found = found(used, item == DataItem.AMOUNT);
        boolean certain = used.stream().allMatch(Candidate::certain);
        // A few words beside a label do not settle it if another part of the page says more.
        boolean moreToRead = item == DataItem.WHO_CAN_APPLY
                && parts.stream()
                        .filter(part -> part.mayAnswer().contains(item))
                        .anyMatch(part -> all.stream()
                                .noneMatch(one -> one.value() instanceof Value.Text text
                                        && text.text().equals(part.evidence().text())));
        // Whichever rule read it.
        boolean knownFault = site != null
                && (site.oftenWrong().contains(item)
                        || found.stream().anyMatch(one -> site.isPlaceholder(item, one.value())));
        boolean clear = sure && certain && found.size() == 1 && !moreToRead && !knownFault;
        return new ItemReading(clear ? Mark.CLEAR : Mark.UNCLEAR, found);
    }

    /**
     * The same value found twice is one value with two pieces of evidence.
     *
     * @param endsTogether whether to make one amount of a least and a most that are given apart
     */
    private List<ItemReading.Found> found(List<Candidate> candidates, boolean endsTogether) {
        var groups = new LinkedHashMap<Object, List<Candidate>>();
        for (Candidate candidate : candidates) {
            groups.computeIfAbsent(sameAs(candidate), _ -> new ArrayList<>()).add(candidate);
        }
        List<ItemReading.Found> found = new ArrayList<>();
        for (List<Candidate> group : groups.values().stream().limit(MOST_FOUND).toList()) {
            found.add(new ItemReading.Found(group.getFirst().value(), evidenceOf(group)));
        }
        return List.copyOf(endsTogether ? withEndsTogether(found) : found);
    }

    private static Object sameAs(Candidate candidate) {
        return switch (candidate.value()) {
            case null -> candidate.text();
            case Value.Text text ->
                new Value.Text(
                        text.text().replace('’', '\'').toLowerCase(Locale.UK).replaceFirst("\\.$", ""));
            case Value value -> value;
        };
    }

    /** One amount, where the page gives the least and the most by themselves. */
    private static List<ItemReading.Found> withEndsTogether(List<ItemReading.Found> found) {
        if (found.size() == 2
                && found.get(0).value() instanceof Value.Amount one
                && found.get(1).value() instanceof Value.Amount other) {
            Value.Amount least = one.max() == null ? one : other;
            Value.Amount most = one.max() == null ? other : one;
            if (least.max() == null
                    && most.min() == null
                    && least.min() != null
                    && most.max() != null
                    && least.min() <= most.max()) {
                var evidence = new ArrayList<>(found.get(0).evidence());
                evidence.addAll(found.get(1).evidence());
                return List.of(new ItemReading.Found(new Value.Amount(least.min(), most.max()), List.copyOf(evidence)));
            }
        }
        return found;
    }

    private List<Evidence> evidenceOf(List<Candidate> group) {
        return group.stream()
                .map(candidate -> shortened(candidate.text(), LONGEST_EVIDENCE))
                .distinct()
                .limit(MOST_FOUND)
                .map(this::evidence)
                .toList();
    }

    private Evidence evidence(String text) {
        return new Evidence(address, text, Evidence.ReadBy.CODE, fetchedAt);
    }

    private static String shortened(String text, int longest) {
        return text.length() <= longest ? text : text.substring(0, longest).strip() + "…";
    }

    // No longer than can be used, as headings within headings would otherwise have the same lines put together often.
    private static String joined(List<PageLine> lines, String between) {
        var joined = new StringBuilder();
        for (PageLine line : lines) {
            if (joined.length() > LONGEST_PART) {
                break;
            }
            joined.append(joined.isEmpty() ? "" : between).append(line.text());
        }
        return joined.toString();
    }
}
