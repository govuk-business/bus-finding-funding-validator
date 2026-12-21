package uk.gov.business.fundingvalidator.page;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Finds email addresses and telephone numbers in text, so they can be removed. Where it cannot be sure, it takes out
 * more and not less, but it leaves amounts of money and dates alone.
 */
final class ContactDetails {

    static final String EMAIL_REMOVED = "[email address removed]";
    static final String TELEPHONE_REMOVED = "[telephone number removed]";

    // The marks people put between the digits of a telephone number, with the kinds of space and dash web pages use.
    private static final String BETWEEN = "[\\s\\u00a0\\u2000-\\u2015\\u202f().-]{0,3}";

    // The possessive "+" after a part means it is never tried again in a shorter form, so a long run of letters on a
    // page cannot make this slow.
    private static final String EMAIL = "[\\p{L}\\p{N}._%+'-]{1,64}+"
            + "(?:@|\\s?[\\[(]\\s?at\\s?[\\])]\\s?)"
            + "[\\p{L}\\p{N}-]++(?:(?:\\.|%2e|\\s?[\\[(]\\s?dot\\s?[\\])]\\s?)[\\p{L}\\p{N}-]++)++";

    // Not part of a longer number or an amount.
    private static final String NOT_WITHIN_NUMBER = "(?<![\\d£])(?<!\\d[.,/])";
    // A date such as 01-02-2027.
    private static final String NOT_DATE = "(?!\\d{2}[-. ]\\d{2}[-. ]\\d{4}(?!\\d))";
    private static final String WITH_COUNTRY = "(?:\\+|00)[1-9]\\d{0,2}(?:" + BETWEEN + "\\d){6,13}";
    // As it is written in a link to a messaging service, with no "+".
    private static final String WITH_COUNTRY_UNMARKED = "44[1235789]\\d{8,9}";
    private static final String IN_UK = "\\(?0[1235789](?:" + BETWEEN + "\\d){8,9}";
    private static final String TELEPHONE = NOT_WITHIN_NUMBER + NOT_DATE + "(?:" + WITH_COUNTRY + "|"
            + WITH_COUNTRY_UNMARKED + "|" + IN_UK + ")(?!\\d)";

    private static final Pattern EITHER =
            Pattern.compile("(" + EMAIL + ")|" + TELEPHONE, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Other ways of writing "@" and "+", in links and in data for machines.
    private static final Pattern HIDDEN_AT =
            Pattern.compile("%40|\\\\u0040|&#64;|&#x40;|&commat;", Pattern.CASE_INSENSITIVE);
    private static final Pattern HIDDEN_PLUS = Pattern.compile("%2b|\\\\u002b", Pattern.CASE_INSENSITIVE);

    private ContactDetails() {}

    static List<Found> find(CharSequence text) {
        var found = new ArrayList<Found>();
        var matcher = EITHER.matcher(text);
        while (matcher.find()) {
            found.add(new Found(
                    matcher.start(), matcher.end(), matcher.group(1) == null ? TELEPHONE_REMOVED : EMAIL_REMOVED));
        }
        return found;
    }

    /** For text that is not plain words, such as a link or data for machines, where a detail can be disguised. */
    static String removeHidden(String text) {
        String shown =
                HIDDEN_PLUS.matcher(HIDDEN_AT.matcher(text).replaceAll("@")).replaceAll("+");
        // Left exactly as it was if there is nothing to remove.
        return find(shown).isEmpty() ? text : remove(shown);
    }

    static String remove(String text) {
        return Found.remove(text, find(text));
    }
}
