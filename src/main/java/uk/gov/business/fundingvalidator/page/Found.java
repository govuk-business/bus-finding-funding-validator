package uk.gov.business.fundingvalidator.page;

import java.util.List;

/** Where something to remove is in a text, and what to put in its place. */
record Found(int start, int end, String replacement) {

    /** The text without what was found in it, which is given in order. */
    static String remove(String text, List<Found> found) {
        if (found.isEmpty()) {
            return text;
        }
        // Put together from the start, as changing a long text in many places is slow.
        var result = new StringBuilder(text.length());
        int kept = 0;
        for (Found one : found) {
            result.append(text, kept, one.start()).append(one.replacement());
            kept = one.end();
        }
        return result.append(text, kept, text.length()).toString();
    }
}
