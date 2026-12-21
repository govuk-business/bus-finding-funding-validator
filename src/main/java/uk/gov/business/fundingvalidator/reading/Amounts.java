package uk.gov.business.fundingvalidator.reading;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.reading.Phrases.End;

/** Reads how much a business can get, where it is written as an amount in pounds or as a range. */
final class Amounts {

    // Commas are only between thousands, so "£5000,000" is not read: there is no telling what was meant.
    private static final String NUMBER = "(\\d{1,3}(?:,\\d{3}){1,3}|\\d{1,12})(\\.\\d{1,2})?";
    private static final String SCALE = "(?:\\s*(k|thousand|m|mn|million|bn|billion)\\b)?";
    private static final String POUNDS = "£\\s*" + NUMBER + SCALE;
    private static final String FUNDING = "(?:(?:grants?|loans?|awards?|funding|investments?|equity)\\s+(?:of\\s+)?)?";

    // "£500 and £900" by itself is two amounts, and not a range.
    private static final Pattern RANGE =
            pattern(FUNDING + "(?:from\\s+)?" + POUNDS + "\\s*(?:to|up to|-|–|—)\\s*(?:£\\s*)?" + NUMBER + SCALE);
    private static final Pattern BETWEEN =
            pattern(FUNDING + "between\\s+" + POUNDS + "\\s*(?:and|to|-|–|—)\\s*(?:£\\s*)?" + NUMBER + SCALE);
    private static final Pattern UP_TO =
            pattern(FUNDING + "(?:up to(?: a maximum of)?|(?:a )?maximum(?: of)?|no more than)\\s+" + POUNDS);
    private static final Pattern FROM =
            pattern(FUNDING + "(?:from|(?:a )?minimum(?: of)?|at least|starting (?:at|from))\\s+" + POUNDS);
    private static final Pattern ALONE = pattern(POUNDS);

    // Below this, the first number of "£1 to £5 million" could be in millions too.
    private static final long SURELY_POUNDS = 1_000;

    private Amounts() {}

    /** The amount, if the words are an amount or a range and nothing else that could change what it means. */
    static Optional<Value.Amount> read(String words, End end) {
        String text = words.strip().replaceFirst("\\.$", "");
        Matcher range = RANGE.matcher(text);
        if (!range.matches()) {
            range = BETWEEN.matcher(text);
        }
        if (range.matches()) {
            if (end != End.EITHER) {
                return Optional.empty();
            }
            Long min = pounds(range, 1);
            Long max = pounds(range, 4);
            boolean sameScale =
                    range.group(3) != null || range.group(6) == null || (min != null && min >= SURELY_POUNDS);
            return min == null || max == null || !sameScale || min > max
                    ? Optional.empty()
                    : Optional.of(new Value.Amount(min, max));
        }
        Matcher upTo = UP_TO.matcher(text);
        if (upTo.matches()) {
            return end == End.MIN ? Optional.empty() : amount(null, pounds(upTo, 1));
        }
        Matcher from = FROM.matcher(text);
        if (from.matches()) {
            return end == End.MAX ? Optional.empty() : amount(pounds(from, 1), null);
        }
        Matcher alone = ALONE.matcher(text);
        // An amount alone could be the most, the least or the only amount, unless the label says which.
        if (!alone.matches() || end == End.EITHER) {
            return Optional.empty();
        }
        Long pounds = pounds(alone, 1);
        return end == End.MIN ? amount(pounds, null) : amount(null, pounds);
    }

    private static Optional<Value.Amount> amount(@Nullable Long min, @Nullable Long max) {
        return min == null && max == null ? Optional.empty() : Optional.of(new Value.Amount(min, max));
    }

    /** Null if it is not a whole number of pounds, which is all that a scheme can hold. */
    private static @Nullable Long pounds(Matcher matcher, int group) {
        String pence = matcher.group(group + 1);
        var number = new BigDecimal(matcher.group(group).replace(",", "") + (pence == null ? "" : pence));
        String scale = matcher.group(group + 2);
        long times = switch (scale == null ? "" : scale.toLowerCase(Locale.ROOT)) {
            case "k", "thousand" -> 1_000;
            case "m", "mn", "million" -> 1_000_000;
            case "bn", "billion" -> 1_000_000_000;
            default -> 1;
        };
        try {
            return number.multiply(BigDecimal.valueOf(times)).longValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    private static Pattern pattern(String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
    }
}
