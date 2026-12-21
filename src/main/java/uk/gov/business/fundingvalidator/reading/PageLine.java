package uk.gov.business.fundingvalidator.reading;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.page.TextLine;

/**
 * A line of a page, with what its tags say about it.
 *
 * @param level how it stands as a heading: 1 to 6 for the tags of those names, then the other ways that pages write
 *     one, or {@link #NOT_HEADING}
 * @param row the table row it is in
 * @param cell the cell of that row
 * @param list the list of terms and details that it is in
 * @param details the part of the page that a person opens to read it, if it is in one
 * @param block the nearest tag that is not part of a line, such as a paragraph
 * @param start the words up to the first change of tag, such as a label in bold
 * @param startIsBold whether those words are in bold
 * @param time the one date in the line that is marked up as a date
 */
record PageLine(
        String text,
        int level,
        @Nullable Element row,
        @Nullable Element cell,
        @Nullable Element list,
        @Nullable Element details,
        @Nullable Element block,
        String start,
        boolean startIsBold,
        @Nullable Element time) {

    static final int IN_BOLD = 7;
    static final int TERM = 8;
    static final int ENDS_WITH_COLON = 9;
    static final int NOT_HEADING = 99;

    // What a page shows as no longer true.
    private static final Set<String> CROSSED_OUT = Set.of("del", "s");
    // A date, with or without a time. Two dates with a stroke between them are a period.
    private static final Pattern DATE_FIRST = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:[Tt\\s].*)?");
    private static final int LONGEST_HEADING = 150;

    /** The lines a person would read as the page's own, so not its menus or its footer. */
    static List<PageLine> of(Document page) {
        var lines = new ArrayList<PageLine>();
        for (TextLine line : TextLine.of(page)) {
            PageLine one = of(line);
            if (one != null) {
                lines.add(one);
            }
        }
        return lines;
    }

    boolean isHeading() {
        return level != NOT_HEADING;
    }

    /** The day that is meant, where the words give no year and the page marks up the date in full. */
    @Nullable LocalDate dateFromTime(String words) {
        if (time == null) {
            return null;
        }
        String datetime = time.attr("datetime").strip();
        String inWords = tidy(time.text());
        if (!DATE_FIRST.matcher(datetime).matches() || inWords.isEmpty()) {
            return null;
        }
        String day = datetime.substring(0, 10);
        LocalDate date = Dates.read(day).orElse(null);
        // The two must agree, as some sites always mark up the same date, such as when the page was written.
        return date != null
                        && Dates.read(inWords + " " + date.getYear())
                                .filter(date::equals)
                                .isPresent()
                        && Dates.read(words.replace(inWords, day)).isPresent()
                ? date
                : null;
    }

    static String tidy(String text) {
        return text.replaceAll("[\\s\\u00a0\\u200b]+", " ").strip();
    }

    private static @Nullable PageLine of(TextLine line) {
        int level = NOT_HEADING;
        Element row = null;
        Element cell = null;
        Element list = null;
        Element details = null;
        Element block = null;
        boolean withinLine = true;
        // One walk up the tags. Looking for each by name would be slow on a page with a great many lines.
        for (Node node = line.parts().getFirst().parent(); node instanceof Element tag; node = tag.parent()) {
            withinLine &= TextLine.WITHIN_LINE.contains(tag.normalName());
            if (!withinLine && CROSSED_OUT.contains(tag.normalName())) {
                return null;
            }
            block = block == null && !withinLine ? tag : block;
            switch (tag.normalName()) {
                case "head", "nav", "footer" -> {
                    return null;
                }
                case "h1", "h2", "h3", "h4", "h5", "h6" ->
                    level = tag.normalName().charAt(1) - '0';
                case "summary", "legend", "caption" -> level = Math.min(level, IN_BOLD);
                case "dt" -> level = Math.min(level, TERM);
                case "dl" -> list = list == null ? tag : list;
                case "details" -> details = details == null ? tag : details;
                case "td", "th" -> cell = cell == null ? tag : cell;
                case "tr" -> row = row == null ? tag : row;
                default -> {}
            }
        }

        var joined = new StringBuilder();
        String start = "";
        boolean startIsBold = false;
        boolean allBold = true;
        Element time = null;
        boolean manyTimes = false;
        for (TextNode part : line.parts()) {
            boolean bold = false;
            boolean crossedOut = false;
            Element dated = null;
            for (Node node = part.parent();
                    node instanceof Element tag && TextLine.WITHIN_LINE.contains(tag.normalName());
                    node = tag.parent()) {
                bold |= tag.normalName().equals("b") || tag.normalName().equals("strong");
                crossedOut |= CROSSED_OUT.contains(tag.normalName());
                dated = tag.normalName().equals("time") ? tag : dated;
            }
            if (crossedOut) {
                continue;
            }
            joined.append(part.getWholeText());
            String words = tidy(part.getWholeText());
            if (words.isEmpty()) {
                continue;
            }
            if (dated != null && dated != time) {
                manyTimes |= time != null;
                time = dated;
            }
            if (start.isEmpty()) {
                start = words;
                startIsBold = bold;
            }
            allBold &= bold;
        }
        String text = tidy(joined.toString());
        if (text.isEmpty()) {
            return null;
        }
        if (level == NOT_HEADING && text.length() <= LONGEST_HEADING) {
            // "Eligibility: small businesses", all in bold, has its own value.
            if (allBold && text.indexOf(':') != -1 && !text.endsWith(":")) {
                level = NOT_HEADING;
            } else if (allBold) {
                level = IN_BOLD;
            } else if (text.endsWith(":")) {
                level = ENDS_WITH_COLON;
            }
        }
        return new PageLine(text, level, row, cell, list, details, block, start, startIsBold, manyTimes ? null : time);
    }
}
