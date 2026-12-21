package uk.gov.business.fundingvalidator.reading;

import static uk.gov.business.fundingvalidator.constants.DataItem.AMOUNT;
import static uk.gov.business.fundingvalidator.constants.DataItem.AREAS;
import static uk.gov.business.fundingvalidator.constants.DataItem.BUSINESS_STAGES;
import static uk.gov.business.fundingvalidator.constants.DataItem.CLOSES_ON;
import static uk.gov.business.fundingvalidator.constants.DataItem.DECISION_TIME;
import static uk.gov.business.fundingvalidator.constants.DataItem.ELIGIBILITY;
import static uk.gov.business.fundingvalidator.constants.DataItem.FEES;
import static uk.gov.business.fundingvalidator.constants.DataItem.INTEREST_RATE;
import static uk.gov.business.fundingvalidator.constants.DataItem.LEGAL_STRUCTURES;
import static uk.gov.business.fundingvalidator.constants.DataItem.PROVIDER;
import static uk.gov.business.fundingvalidator.constants.DataItem.PURPOSES;
import static uk.gov.business.fundingvalidator.constants.DataItem.REPAYMENT_TERM;
import static uk.gov.business.fundingvalidator.constants.DataItem.SECTORS;
import static uk.gov.business.fundingvalidator.constants.DataItem.SPEND_TYPES;
import static uk.gov.business.fundingvalidator.constants.DataItem.STATUS;
import static uk.gov.business.fundingvalidator.constants.DataItem.TYPE;
import static uk.gov.business.fundingvalidator.constants.DataItem.WHO_CAN_APPLY;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * The words that pages use for a scheme's details. Every label and heading that is looked for is here, written as
 * {@link #plain} leaves it.
 */
final class Phrases {

    /** Which end of an amount a label gives, whatever the words after it say. */
    enum End {
        EITHER,
        MIN,
        MAX
    }

    /**
     * @param sure false if the label often means something else, such as the money in a whole fund. It is then used only
     *     if no better label is found, and is marked unclear
     */
    record Label(DataItem item, boolean sure, End end) {}

    private record Heading(Pattern words, Set<DataItem> mayAnswer) {}

    private static final int LONGEST_LABEL = 60;
    private static final int LONGEST_HEADING = 150;

    private static final Map<String, Label> LABELS = new HashMap<>();

    static {
        sure(
                PROVIDER,
                "provider",
                "funding provider",
                "grant provider",
                "loan provider",
                "provided by",
                "delivered by",
                "run by",
                "managed by",
                "administered by",
                "organiser",
                "organisers",
                "organizer",
                "lender");
        unsure(PROVIDER, "funder", "funded by", "funding organisation", "organisation");
        sure(TYPE, "type of funding", "funding type", "type of finance", "finance type");
        sure(
                WHO_CAN_APPLY,
                "who can apply",
                "who it's for",
                "who is it for",
                "who's it for",
                "who this is for",
                "open to");
        sure(STATUS, "status", "application status", "funding status", "fund status", "grant status", "scheme status");
        sure(AREAS, "area", "areas", "area covered", "areas covered", "region", "regions", "available in");
        unsure(AREAS, "location", "locations");
        sure(
                CLOSES_ON,
                "closing date",
                "closing date for applications",
                "close date",
                "closes",
                "closes on",
                "applications close",
                "applications close on",
                "application closing date",
                "deadline",
                "deadline for applications",
                "application deadline",
                "applications deadline",
                "last date to apply",
                "apply by");
        sure(DECISION_TIME, "decision time", "time to decision", "how long a decision takes");
        sure(INTEREST_RATE, "interest rate", "interest rates");
        sure(REPAYMENT_TERM, "repayment term", "repayment terms", "repayment period", "loan term", "loan terms");
        sure(FEES, "fee", "fees", "arrangement fee", "fees and charges");
        sure(
                AMOUNT,
                "amount",
                "grant amount",
                "loan amount",
                "funding amount",
                "award amount",
                "investment amount",
                "amount of funding",
                "grant size",
                "loan size",
                "grant value",
                "how much you can get",
                "how much can you get",
                "how much can i get",
                "how much you can borrow",
                "how much can you borrow",
                "how much can i borrow",
                "how much you can apply for",
                "how much can you apply for");
        unsure(AMOUNT, "funding available", "grant available", "grants available", "loans available", "value");
        for (String of : List.of("amount", "grant", "loan", "award", "funding", "grant amount", "loan amount")) {
            LABELS.put("minimum " + of, new Label(AMOUNT, true, End.MIN));
            LABELS.put("maximum " + of, new Label(AMOUNT, true, End.MAX));
        }
    }

    private static final Heading WHAT_FOR = heading(
            "(?:in)?eligible (?:costs?|activit|expenditure|spend|projects?|uses?)"
                    + "|(?:use|spend) (?:it|the|this|your)\\b|(?:be|is) (?:used|spent) (?:for|on)"
                    + "|use of (?:the )?(?:funds?|funding|money|loan|grant)\\b"
                    + "|what (?:the |this |we |we'll |it )?(?:\\w+ )?(?:can |will |does )?(?:funds?|covers?|pays? for)\\b"
                    + "|what (?:can|will|does) the \\w+ (?:fund|cover|pay for)\\b"
                    + "|what (?:you can|can you|can i) get funding for|projects? supported|what is (?:not )?(?:funded|covered)",
            PURPOSES,
            SPEND_TYPES);

    private static final List<Heading> HEADINGS = List.of(
            heading("\\bsectors?\\b|\\bindustr(?:y|ies)\\b", SECTORS),
            heading(
                    "\\bstages? of (?:your )?business|\\bbusiness stages?\\b|\\bhow long\\b.*\\btrading\\b",
                    BUSINESS_STAGES),
            heading(
                    "\\btypes? of (?:business(?:es)?|organisations?|company|companies)\\b|\\b(?:business|organisation|applicant) types?\\b"
                            + "|\\blegal (?:status|structures?|form)\\b",
                    LEGAL_STRUCTURES),
            heading(
                    "\\b(?:can|can't|cannot|may|should|could) (?:\\w+ )?apply\\b|\\b(?:in)?eligib"
                            + "|\\bwho(?:'s| is|) (?:it|this|the \\w+(?: \\w+)?)(?:'s| is)? (?:it )?for\\b|\\bopen to\\b"
                            + "|\\bdo (?:i|you|we) qualify\\b|\\bqualifying criteria\\b|\\bexclusions?\\b",
                    WHO_CAN_APPLY,
                    ELIGIBILITY,
                    SECTORS,
                    BUSINESS_STAGES,
                    LEGAL_STRUCTURES));

    private Phrases() {}

    /** The label that these words are, or null if they are not one. */
    static @Nullable Label label(String words) {
        return words.length() > LONGEST_LABEL ? null : LABELS.get(plain(words));
    }

    /** What the part of a page under this heading may help to decide, which is nothing for most headings. */
    static Set<DataItem> mayAnswer(String heading) {
        if (heading.length() > LONGEST_HEADING) {
            return Set.of();
        }
        String plain = plain(heading);
        var mayAnswer = EnumSet.noneOf(DataItem.class);
        // Taken out before the rest is looked at, as "eligible costs" is not about who is eligible.
        String rest = WHAT_FOR.words.matcher(plain).replaceAll(" ");
        if (!rest.equals(plain)) {
            mayAnswer.addAll(WHAT_FOR.mayAnswer);
        }
        for (Heading one : HEADINGS) {
            if (one.words.matcher(rest).find()) {
                mayAnswer.addAll(one.mayAnswer);
            }
        }
        return Collections.unmodifiableSet(mayAnswer);
    }

    /** Words without what differs from page to page: capitals, kinds of apostrophe, a number before, a mark after. */
    static String plain(String words) {
        return words.replace('’', '\'')
                .toLowerCase(Locale.UK)
                .replaceFirst("^[\\d.)\\s•*-]+", "")
                .replaceFirst("[\\s:?.*-]++$", "");
    }

    private static void sure(DataItem item, String... labels) {
        for (String label : labels) {
            LABELS.put(label, new Label(item, true, End.EITHER));
        }
    }

    private static void unsure(DataItem item, String... labels) {
        for (String label : labels) {
            LABELS.put(label, new Label(item, false, End.EITHER));
        }
    }

    private static Heading heading(String words, DataItem first, DataItem... others) {
        return new Heading(Pattern.compile(words), Collections.unmodifiableSet(EnumSet.of(first, others)));
    }
}
