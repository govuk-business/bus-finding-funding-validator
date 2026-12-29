package uk.gov.business.fundingvalidator.aireading;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.reading.Amounts;

/**
 * Stands in for an AI model, for tests and for trying the validator on a developer's computer. It calls nothing and
 * costs nothing. It reads with a few fixed rules, so the same page always gives the same reply.
 *
 * <p>What it suggests is often wrong, as a model's suggestion can be. It is there to show how a suggestion is checked,
 * kept and shown, and is not for use where schemes are published.
 */
public final class MadeUpAiReader implements AiReader {

    /** The name it is recorded under, in place of a model's. */
    public static final String MODEL = "made-up";

    private static final String INSTRUCTIONS_VERSION = "made-up-1";
    private static final int MOST_SECTORS = 5;
    private static final List<String> COUNTRIES = List.of("England", "Scotland", "Wales", "Northern Ireland");
    private static final Pattern ABOUT_FUNDING = pattern("\\b(grants?|loans?|funds?|funding|finance|investments?)\\b");
    private static final Pattern SEVERAL = pattern("\\b(schemes|grants|loans|funds)\\b");
    private static final Pattern MONEY = pattern("£\\s*\\d");
    private static final Pattern WHOLE_UK = pattern("\\b(anywhere in|across|throughout) the (UK|United Kingdom)\\b");
    private static final Pattern ANY_SECTOR = pattern("\\b(all|any) sectors?\\b");

    @Override
    public String name() {
        return MODEL;
    }

    @Override
    public AiAnswer read(AiRequest request) {
        // A line too long to be the words for a value is not read. Part of one would not pass the checks.
        List<String> lines = request.text()
                .lines()
                .filter(line -> line.length() <= AiReplyCheck.LONGEST_SENTENCE)
                .toList();
        return new AiAnswer(reply(lines, request.sectors()), MODEL, INSTRUCTIONS_VERSION, 0, 0, 0);
    }

    private static AiReply reply(List<String> lines, List<Sector> sectors) {
        String first = lines.isEmpty() ? null : lines.getFirst();
        String aboutFunding = first(lines, ABOUT_FUNDING);
        AiPageKind kind;
        String kindWords;
        if (aboutFunding == null) {
            kind = AiPageKind.NOT_FUNDING;
            kindWords = first;
        } else if (first != null && SEVERAL.matcher(first).find()) {
            // A page whose first line, most often its main heading, is about several.
            kind = AiPageKind.SEVERAL_SCHEMES;
            kindWords = first;
        } else {
            kind = AiPageKind.ONE_SCHEME;
            kindWords = aboutFunding;
        }
        return new AiReply(kind, kindWords, amount(lines), areas(lines), sectors(lines, sectors));
    }

    // The first line with an amount in pounds. One amount is taken as the most, and more as the least and the most.
    private static AiReply.Amount amount(List<String> lines) {
        String sentence = first(lines, MONEY);
        if (sentence == null) {
            return new AiReply.Amount(AiSaid.NOT_SAID, null, null, null);
        }
        Set<Long> pounds = Amounts.poundsIn(sentence);
        Long max = pounds.isEmpty() ? null : Collections.max(pounds);
        Long min = pounds.size() > 1 ? Collections.min(pounds) : null;
        return new AiReply.Amount(AiSaid.GIVEN, min, max, sentence);
    }

    // A line that says the whole of the UK, or else each country of the UK with the first line that names it.
    private static AiReply.Areas areas(List<String> lines) {
        String wholeUk = first(lines, WHOLE_UK);
        if (wholeUk != null) {
            return new AiReply.Areas(AiSaid.NO_LIMIT, wholeUk, List.of());
        }
        var places = new ArrayList<AiReply.Place>();
        for (String country : COUNTRIES) {
            String sentence = first(lines, line -> line.contains(country));
            if (sentence != null) {
                places.add(new AiReply.Place(country, sentence));
            }
        }
        return new AiReply.Areas(places.isEmpty() ? AiSaid.NOT_SAID : AiSaid.GIVEN, null, places);
    }

    // A line that says any sector, or else each sector whose code is in a line as words, such as "life sciences".
    private static AiReply.Sectors sectors(List<String> lines, List<Sector> sectors) {
        String any = first(lines, ANY_SECTOR);
        if (any != null) {
            return new AiReply.Sectors(AiSaid.NO_LIMIT, any, List.of());
        }
        var values = new ArrayList<AiReply.SectorValue>();
        for (Sector sector : sectors) {
            // "Other" is in most pages, and says nothing about a sector.
            if (sector.code().equals("other") || values.size() == MOST_SECTORS) {
                continue;
            }
            Pattern words = pattern("\\b" + Pattern.quote(sector.code().replace('-', ' ')) + "\\b");
            String sentence = first(lines, words);
            if (sentence != null) {
                values.add(new AiReply.SectorValue(sector.code(), sentence));
            }
        }
        return new AiReply.Sectors(values.isEmpty() ? AiSaid.NOT_SAID : AiSaid.GIVEN, null, values);
    }

    private static @Nullable String first(List<String> lines, Pattern words) {
        return first(lines, line -> words.matcher(line).find());
    }

    private static @Nullable String first(List<String> lines, Predicate<String> has) {
        return lines.stream().filter(has).findFirst().orElse(null);
    }

    private static Pattern pattern(String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
    }
}
