package uk.gov.business.fundingvalidator.reading;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Reads a date written in one of the usual ways in the UK, where the day comes before the month. */
final class Dates {

    private static final List<String> MONTHS =
            List.of("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec");
    private static final String MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?"
            + "|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\b\\.?";
    private static final String DAY = "(\\d{1,2})(?:st|nd|rd|th)?";
    private static final Pattern DATE = Pattern.compile(
            "(?<!\\d)(?:" + DAY + "\\s+(?:of\\s+)?" + MONTH + ",?\\s+(\\d{4})"
                    + "|\\b" + MONTH + "\\s+" + DAY + ",?\\s+(\\d{4})"
                    + "|(\\d{4})-(\\d{2})-(\\d{2})"
                    + "|(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4}|\\d{2}))(?!\\d)",
            Pattern.CASE_INSENSITIVE);

    // What can be beside a date without changing which day it is.
    private static final Pattern BESIDE = Pattern.compile(
            "(?:mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:day)?"
                    + "|\\d{1,2}[:.]\\d{2}(?:am|pm)?|\\d{1,2}(?:am|pm|noon|midday|midnight)|noon|midday|midnight|gmt|bst|at|on|by|the",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACE_IN_TIME =
            Pattern.compile("(?<=\\d)\\s+(?=(?:am|pm|noon|midday|midnight)\\b)", Pattern.CASE_INSENSITIVE);

    private Dates() {}

    /** The date, if the words are a date and nothing else that could change what it means. */
    static Optional<LocalDate> read(String words) {
        List<MatchResult> dates = DATE.matcher(words).results().limit(2).toList();
        if (dates.size() != 1) {
            return Optional.empty();
        }
        MatchResult date = dates.getFirst();
        String beside = words.substring(0, date.start()) + " " + words.substring(date.end());
        for (String word : SPACE_IN_TIME.matcher(beside).replaceAll("").split("[\\s,;()]+|\\.(?=\\s|$)")) {
            if (!word.isEmpty() && !BESIDE.matcher(word).matches()) {
                return Optional.empty();
            }
        }
        return toDate(date);
    }

    static boolean mentions(String words) {
        return DATE.matcher(words).find();
    }

    private static Optional<LocalDate> toDate(MatchResult date) {
        try {
            if (date.group(1) != null) {
                return Optional.of(LocalDate.of(number(date, 3), month(date.group(2)), number(date, 1)));
            }
            if (date.group(4) != null) {
                return Optional.of(LocalDate.of(number(date, 6), month(date.group(4)), number(date, 5)));
            }
            if (date.group(7) != null) {
                return Optional.of(LocalDate.of(number(date, 7), number(date, 8), number(date, 9)));
            }
            int year = number(date, 12);
            return Optional.of(LocalDate.of(year < 100 ? 2000 + year : year, number(date, 11), number(date, 10)));
        } catch (DateTimeException e) {
            // There is no such day.
            return Optional.empty();
        }
    }

    private static int number(MatchResult date, int group) {
        return Integer.parseInt(date.group(group));
    }

    private static int month(String name) {
        return MONTHS.indexOf(name.substring(0, 3).toLowerCase(Locale.ROOT)) + 1;
    }
}
