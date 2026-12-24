package uk.gov.business.fundingvalidator.reading;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.reading.Phrases.End;

/** Reads how much a business can get, where it is written as an amount in pounds or as a range. */
public final class Amounts {

    // Commas are only between thousands, so "£5000,000" is not read: there is no telling what was meant.
    private static final String NUMBER = "(\\d{1,3}(?:,\\d{3}){1,3}|\\d{1,12})(\\.\\d{1,2})?";
    private static final String SCALE_WORD = "\\s*(k|thousand|m|mn|million|bn|billion)\\b";
    private static final String SCALE = "(?:" + SCALE_WORD + ")?";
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
    // Any amount in a sentence, with the number that follows it if that could be the other end of a range. Neither is
    // part of a longer number, and the second is not a percentage.
    private static final Pattern EACH = pattern("(between\\s+)?£\\s*" + NUMBER + "(?![,.]?\\d)" + SCALE
            + "(?:\\s*(to|up to|and|-|–|—)\\s*(£\\s*)?" + NUMBER + "(?![,.]?\\d|\\s*%)" + SCALE + ")?");
    private static final Pattern CARRIES_ON = pattern("[,.]\\d|" + SCALE_WORD);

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

    /**
     * Every amount in pounds that the words give, whatever they say about it. It is for checking that a figure read
     * some other way is one the words give, so it leaves out a number that may not be pounds.
     *
     * <ul>
     *   <li>A number with a pound sign is an amount.
     *   <li>A number with none is an amount only as the other end of a range, as in "£5,000 to 25,000" or "between
     *       £500 and 900". It cannot be less than the first, so the year in "£25,000 to 2027" is left out, and so are
     *       "£5,000 and 12 hours of advice" and "£10,000 and 50% of the cost".
     *   <li>"£1 to £5 million" gives one million as well as one pound, as there is no telling here which is meant.
     *       That is only for a range, and only where it would not be more than the other end: "£500 to £2 million"
     *       and "£500,000 to £2 million" give only what is written.
     * </ul>
     */
    public static Set<Long> poundsIn(String words) {
        var all = new LinkedHashSet<Long>();
        Matcher each = EACH.matcher(words);
        while (each.find()) {
            Long first = pounds(each.group(2), each.group(3), each.group(4));
            add(all, first);
            if (each.group(7) == null) {
                continue;
            }
            Long second = pounds(each.group(7), each.group(8), each.group(9));
            boolean range = each.group(1) != null || !each.group(5).equalsIgnoreCase("and");
            boolean otherEnd = each.group(6) != null || (range && first != null && second != null && second >= first);
            if (!otherEnd) {
                continue;
            }
            add(all, second);
            if (range && each.group(4) == null && each.group(9) != null && first != null && first < SURELY_POUNDS) {
                Long scaled = pounds(each.group(2), each.group(3), each.group(9));
                if (scaled != null && second != null && scaled <= second) {
                    all.add(scaled);
                }
            }
        }
        return all;
    }

    /**
     * Whether what follows a number is part of it: more of its digits, or its scale. So "£50" is not the amount in
     * "£50,000", nor "£5" in "£5 million".
     */
    public static boolean carriesOn(String after) {
        return CARRIES_ON.matcher(after).lookingAt();
    }

    private static void add(Set<Long> all, @Nullable Long pounds) {
        if (pounds != null) {
            all.add(pounds);
        }
    }

    private static Optional<Value.Amount> amount(@Nullable Long min, @Nullable Long max) {
        return min == null && max == null ? Optional.empty() : Optional.of(new Value.Amount(min, max));
    }

    /** Null if it is not a whole number of pounds, which is all that a scheme can hold. */
    private static @Nullable Long pounds(Matcher matcher, int group) {
        return pounds(matcher.group(group), matcher.group(group + 1), matcher.group(group + 2));
    }

    private static @Nullable Long pounds(String digits, @Nullable String pence, @Nullable String scale) {
        var number = new BigDecimal(digits.replace(",", "") + (pence == null ? "" : pence));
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
