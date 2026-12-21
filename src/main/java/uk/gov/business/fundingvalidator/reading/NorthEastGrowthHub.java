package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * The North East Growth Hub, run by the North East Combined Authority. A scheme's page has a list of its details, a chip
 * saying whether it is open, and a link to whoever provides it.
 */
final class NorthEastGrowthHub implements SiteRules {

    // Only those the general rules do not read. They already read its area, "Open to", grant size and deadline.
    private static final Map<String, DataItem> DETAILS =
            Map.of("Categories", DataItem.TYPE, "Business stage", DataItem.BUSINESS_STAGES);

    @Override
    public boolean covers(String host, String path) {
        return host.equals("growthhub.northeast-ca.gov.uk") && path.matches("/resource/[^/]+/?");
    }

    @Override
    public List<Candidate> read(Document page, Instant fetchedAt) {
        var found = new ArrayList<Candidate>();
        for (Element detail : page.select(".resource-view__detail-item")) {
            Element title = detail.selectFirst("strong");
            DataItem item = title == null ? null : DETAILS.get(SiteRules.label(title));
            if (item != null) {
                // Its categories, such as "Finance & funding", are not the funding data API's types, so a person checks
                // them.
                SiteRules.add(
                        found,
                        item,
                        SiteRules.label(title),
                        SiteRules.after(detail, title.text()),
                        item != DataItem.TYPE);
            }
        }
        Element status = page.selectFirst(".resource-view__open-status-chip");
        if (status != null) {
            SiteRules.add(found, DataItem.STATUS, "Status", status.text(), true);
        }
        // Usually the provider's home page, and not its page about the scheme.
        Element provider = page.selectFirst("p:containsOwn(Provided by) a[href]");
        if (provider != null) {
            SiteRules.add(found, DataItem.URL, "Provided by", provider.attr("href"), false);
        }
        return found;
    }

    // Every scheme it lists says "Open", including pages last updated years ago.
    @Override
    public Set<DataItem> oftenWrong() {
        return Set.of(DataItem.STATUS);
    }
}
