package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * The Tees Valley Combined Authority's directory of business support. A scheme's page has a list of support details,
 * and buttons to the provider's website and, on some pages, to apply.
 */
final class TeesValley implements SiteRules {

    private static final Map<String, DataItem> DETAILS = Map.of(
            "Location", DataItem.AREAS,
            "Business Stage", DataItem.BUSINESS_STAGES,
            "Sector", DataItem.SECTORS);

    @Override
    public boolean covers(String host, String path) {
        return host.equals("teesvalley-ca.gov.uk") && path.matches("/business/business-support/[^/]+/?");
    }

    @Override
    public List<Candidate> read(Document page, Instant fetchedAt) {
        var found = new ArrayList<Candidate>();
        for (Element detail : page.select(".business-support-details li")) {
            Element title = detail.selectFirst("strong");
            DataItem item = title == null ? null : DETAILS.get(SiteRules.label(title));
            if (item != null) {
                SiteRules.add(found, item, SiteRules.label(title), SiteRules.after(detail, title.text()), true);
            }
        }
        // Usually the provider's home page, and not its page about the scheme.
        Element website = page.selectFirst("a[href]:containsOwn(Visit Website)");
        if (website != null) {
            SiteRules.add(found, DataItem.URL, "Visit Website", website.attr("href"), false);
        }
        Element apply = page.selectFirst("a[href]:contains(Apply here)");
        if (apply != null) {
            SiteRules.add(found, DataItem.APPLICATION_URL, "Apply here", apply.attr("href"), true);
        }
        return found;
    }
}
