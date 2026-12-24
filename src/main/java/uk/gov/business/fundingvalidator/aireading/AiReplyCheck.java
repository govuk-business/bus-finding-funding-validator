package uk.gov.business.fundingvalidator.aireading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.reading.Amounts;
import uk.gov.business.fundingvalidator.reading.Evidence;
import uk.gov.business.fundingvalidator.reading.ItemReading.Found;
import uk.gov.business.fundingvalidator.reading.Value;

/**
 * Checks what the AI reader said about a page against the page itself. Only what passes can reach a draft.
 *
 * <ul>
 *   <li>Every value needs its sentence, and the sentence must be on the page, starting and ending with whole words.
 *       If it is not, the value is left out and counted. No words, no value.
 *   <li>Every figure of an amount must be in its sentence. If one is not, the sentence is kept with no figures, so a
 *       person still sees where the page talks about money.
 *   <li>The name of a place must be in its sentence as whole words, as the reader is to give it as the page writes
 *       it.
 *   <li>A sector must be on the funding data API's list.
 *   <li>A page that is not about one scheme gives no values.
 * </ul>
 */
public final class AiReplyCheck {

    /** A longer sentence is not taken as the words for a value, as it could be most of the page. */
    public static final int LONGEST_SENTENCE = 500;

    /** No more places or sectors than this are looked at. */
    public static final int MOST_VALUES = 30;

    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");

    // After the end of some words, this much of what follows is enough to tell whether a number carries on.
    private static final int A_FEW_CHARACTERS = 12;

    private final String page;
    private final String address;
    private final Instant fetchedAt;
    private final Set<String> sectorCodes;
    private int notOnPage;
    private int notOnList;

    private AiReplyCheck(String pageText, String address, Instant fetchedAt, List<Sector> sectors) {
        this.page = plain(pageText);
        this.address = address;
        this.fetchedAt = fetchedAt;
        this.sectorCodes = sectors.stream().map(Sector::code).collect(Collectors.toSet());
    }

    /**
     * @param pageText the words the reader was given, from {@link uk.gov.business.fundingvalidator.reading.PageText}
     * @param address the page
     * @param fetchedAt when the page was fetched
     * @param sectors the funding data API's list of sectors, as it is now
     */
    public static AiSuggestions check(
            AiReply reply, String pageText, String address, Instant fetchedAt, List<Sector> sectors) {
        return new AiReplyCheck(pageText, address, fetchedAt, sectors).check(reply);
    }

    private AiSuggestions check(AiReply reply) {
        // Words for the kind of page are not needed, so only those that are given and are not on the page count.
        String kindWords =
                reply.pageKindWords() == null || tidy(reply.pageKindWords()).isEmpty()
                        ? null
                        : onPage(reply.pageKindWords());
        boolean oneScheme = reply.pageKind() == AiPageKind.ONE_SCHEME;
        AiSuggestions.Item amount = oneScheme ? amount(reply.amount()) : AiSuggestions.Item.NOT_SAID;
        AiSuggestions.Item areas = oneScheme ? areas(reply.areas()) : AiSuggestions.Item.NOT_SAID;
        AiSuggestions.Item sectors = oneScheme ? sectors(reply.sectors()) : AiSuggestions.Item.NOT_SAID;
        return new AiSuggestions(reply.pageKind(), kindWords, amount, areas, sectors, notOnPage, notOnList);
    }

    // An amount is given or not said. Either end of it is left out where there is no limit.
    private AiSuggestions.Item amount(AiReply.Amount amount) {
        if (amount.said() != AiSaid.GIVEN) {
            return AiSuggestions.Item.NOT_SAID;
        }
        String sentence = onPage(amount.sentence());
        if (sentence == null) {
            return AiSuggestions.Item.NOT_SAID;
        }
        Long min = amount.min();
        Long max = amount.max();
        Set<Long> given = Amounts.poundsIn(sentence);
        boolean stands = (min != null || max != null)
                && (min == null || given.contains(min))
                && (max == null || given.contains(max))
                && (min == null || max == null || min <= max);
        Value value = stands ? new Value.Amount(min, max) : null;
        return new AiSuggestions.Item(AiSaid.GIVEN, null, List.of(new Found(value, List.of(evidence(sentence)))));
    }

    private AiSuggestions.Item areas(AiReply.Areas areas) {
        if (areas.said() == AiSaid.NO_LIMIT) {
            return noLimit(areas.sentence());
        }
        if (areas.said() != AiSaid.GIVEN) {
            return AiSuggestions.Item.NOT_SAID;
        }
        var found = new ArrayList<Found>();
        var names = new LinkedHashSet<String>();
        for (AiReply.Place place : areas.places().stream().limit(MOST_VALUES).toList()) {
            String name = place.name() == null ? "" : tidy(place.name());
            // A place given twice is used once, the first time its words stand.
            if (name.isEmpty() || names.contains(name.toLowerCase(Locale.UK))) {
                continue;
            }
            String sentence = onPage(place.sentence());
            if (sentence == null) {
                continue;
            }
            // "Bury" is not in "Shrewsbury", nor "York" in "Yorkshire".
            if (!wholeWordsIn(
                    plain(sentence).toLowerCase(Locale.UK), plain(name).toLowerCase(Locale.UK))) {
                notOnPage++;
                continue;
            }
            names.add(name.toLowerCase(Locale.UK));
            found.add(new Found(new Value.Text(name), List.of(evidence(sentence))));
        }
        return found.isEmpty() ? AiSuggestions.Item.NOT_SAID : new AiSuggestions.Item(AiSaid.GIVEN, null, found);
    }

    private AiSuggestions.Item sectors(AiReply.Sectors sectors) {
        if (sectors.said() == AiSaid.NO_LIMIT) {
            return noLimit(sectors.sentence());
        }
        if (sectors.said() != AiSaid.GIVEN) {
            return AiSuggestions.Item.NOT_SAID;
        }
        var found = new ArrayList<Found>();
        var codes = new LinkedHashSet<String>();
        for (AiReply.SectorValue sector :
                sectors.values().stream().limit(MOST_VALUES).toList()) {
            String code = sector.code() == null ? "" : sector.code().strip();
            // A sector given twice is used once, the first time its words stand.
            if (codes.contains(code)) {
                continue;
            }
            if (!sectorCodes.contains(code)) {
                notOnList++;
                continue;
            }
            String sentence = onPage(sector.sentence());
            if (sentence != null) {
                codes.add(code);
                found.add(new Found(new Value.Text(code), List.of(evidence(sentence))));
            }
        }
        return found.isEmpty() ? AiSuggestions.Item.NOT_SAID : new AiSuggestions.Item(AiSaid.GIVEN, null, found);
    }

    private AiSuggestions.Item noLimit(@Nullable String sentence) {
        String words = onPage(sentence);
        return words == null ? AiSuggestions.Item.NOT_SAID : new AiSuggestions.Item(AiSaid.NO_LIMIT, words, List.of());
    }

    // The sentence, if it is on the page. If it is not, or there is none, what it was for is left out and counted.
    // Punctuation alone is not a sentence.
    private @Nullable String onPage(@Nullable String sentence) {
        String words = sentence == null ? "" : tidy(sentence);
        if (!LETTER_OR_DIGIT.matcher(words).find()
                || words.length() > LONGEST_SENTENCE
                || !wholeWordsIn(page, plain(words))) {
            notOnPage++;
            return null;
        }
        return words;
    }

    /**
     * Whether the words are in the text without starting or ending part of the way through a word or a number. Part of
     * a word or a number can say something else: "Grants of £50" is not in "Grants of £50,000 are available", nor "Up
     * to £5" in "Up to £5 million", nor "Bury" in "Shrewsbury".
     */
    static boolean wholeWordsIn(String text, String words) {
        if (words.isEmpty()) {
            return false;
        }
        for (int start = text.indexOf(words); start >= 0; start = text.indexOf(words, start + 1)) {
            if (!partWay(text, start) && !partWay(text, start + words.length())) {
                return true;
            }
        }
        return false;
    }

    // Whether this place in the text is part of the way through a word or a number.
    private static boolean partWay(String text, int at) {
        if (at == 0 || at == text.length()) {
            return false;
        }
        char before = text.charAt(at - 1);
        char after = text.charAt(at);
        if (Character.isLetterOrDigit(before) && Character.isLetterOrDigit(after)) {
            return true;
        }
        if (before == '£' && Character.isDigit(after)) {
            return true;
        }
        // After the digits of a number so far: before the rest of them, as in "£50" and ",000", or before its scale.
        if (Character.isDigit(before)) {
            return Amounts.carriesOn(text.substring(at, Math.min(text.length(), at + A_FEW_CHARACTERS)));
        }
        // After the comma or the point within a number, as in "£5," and "000", or "£1." and "5 million".
        boolean withinNumber = at > 1 && Character.isDigit(text.charAt(at - 2));
        return (before == ',' || before == '.') && withinNumber && Character.isDigit(after);
    }

    private Evidence evidence(String sentence) {
        return new Evidence(address, sentence, Evidence.ReadBy.AI, fetchedAt);
    }

    private static String tidy(String words) {
        return words.replaceAll("[\\s\\p{Z}\\u200b\\ufeff]+", " ").strip();
    }

    // Words without what a copy of them can change: the kinds of space, of quotation mark and of hyphen.
    private static String plain(String words) {
        return tidy(words)
                .replaceAll("[\\u2018\\u2019\\u201b\\u2032`]", "'")
                .replaceAll("[\\u201c\\u201d\\u201f\\u2033]", "\"")
                .replaceAll("[\\u2010-\\u2015\\u2212]", "-");
    }
}
