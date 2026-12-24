package uk.gov.business.fundingvalidator.reading;

import java.util.stream.Collectors;
import org.jsoup.Jsoup;

/**
 * The words of a page that a person would read as its own, one line to a line. They are the same lines that code
 * reads, so not the page's menus or its footer. It is what the AI reader is given, and what its reply is checked
 * against.
 */
public final class PageText {

    private PageText() {}

    /** @param copy the copy of the page, as it was saved */
    public static String of(String copy) {
        return PageLine.of(Jsoup.parse(copy)).stream().map(PageLine::text).collect(Collectors.joining("\n"));
    }
}
