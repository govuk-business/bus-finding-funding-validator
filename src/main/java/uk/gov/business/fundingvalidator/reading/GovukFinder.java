package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * GOV.UK's business finance support finder. A scheme's page lists the finder's own tags for it at the top, and ends
 * with a button to the organisation's page.
 */
final class GovukFinder implements SiteRules {

    private static final Map<String, DataItem> TAGS = Map.of(
            "Type of support", DataItem.TYPE,
            "Business stage", DataItem.BUSINESS_STAGES,
            "Industry", DataItem.SECTORS,
            "Region", DataItem.AREAS,
            "Number of employees", DataItem.ELIGIBILITY);

    // "on the British Business Bank website", under the button.
    private static final Pattern ORGANISATION = Pattern.compile("on the (.{2,100}) website");

    @Override
    public boolean covers(String host, String path) {
        return host.equals("www.gov.uk") && path.matches("/business-finance-support/[^/]+/?");
    }

    @Override
    public List<Candidate> read(Document page, Instant fetchedAt) {
        var found = new ArrayList<Candidate>();
        for (Element term : page.select(".gem-c-metadata__list > dt")) {
            Element definition = term.nextElementSibling();
            DataItem item = TAGS.get(SiteRules.label(term));
            // The finder's types, such as "Finance and Loan", are not the funding data API's, so a person checks them.
            if (item != null && definition != null && definition.nameIs("dd")) {
                // Long lists are partly behind "Show 12 more", which is not part of the list.
                Element list = definition.clone();
                list.select("summary").remove();
                for (Element more : list.select(".govuk-details__text")) {
                    more.prependText(", ");
                }
                SiteRules.add(
                        found, item, SiteRules.label(term), list.text().replace(" ,", ","), item != DataItem.TYPE);
            }
        }
        Element button = page.selectFirst("a.govuk-button--start[href]");
        if (button != null) {
            SiteRules.add(found, DataItem.URL, "Find out more", button.attr("href"), true);
            Element under = button.nextElementSibling();
            Matcher organisation = ORGANISATION.matcher(under == null ? "" : PageLine.tidy(under.text()));
            if (under != null && under.hasClass("gem-c-button__info-text") && organisation.matches()) {
                // Taken from words about a link, so a person checks it.
                SiteRules.add(found, DataItem.PROVIDER, "Find out more", organisation.group(1), false);
            }
        }
        return found;
    }

    // The spike found tags for the wrong region, such as a fund in Hampshire tagged as in the North East.
    @Override
    public Set<DataItem> oftenWrong() {
        return Set.of(DataItem.AREAS);
    }
}
