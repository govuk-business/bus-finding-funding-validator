package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * Find a Grant, which lists open grants from central government. A grant's page carries its details as data for the
 * page's own script, which is read in place of the words.
 *
 * <p>The closing date is not read from the data. The data gives the minute after the grant closes, such as 1 April
 * at 00:00 for a grant that the page says closes at 11:59pm on 31 March. The general rules read the date the page shows.
 *
 * <p>Every grant must have a closing date, so one that is open all year is given 31 March 2030 instead. That date is
 * marked unclear, for a person to check.
 */
final class FindAGrant implements SiteRules {

    private static final ZoneId UK = ZoneId.of("Europe/London");
    private static final Set<LocalDate> PLACEHOLDER_CLOSING_DATES = Set.of(LocalDate.of(2030, 3, 31));
    private static final Pattern ISO_DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:T[0-9:.+\\-Z]{0,30})?");

    @Override
    public boolean covers(String host, String path) {
        return host.equals("www.find-government-grants.service.gov.uk") && path.matches("/grants/[^/]+/?");
    }

    @Override
    public boolean isPlaceholder(DataItem item, @Nullable Value value) {
        return item == DataItem.CLOSES_ON
                && value instanceof Value.Day day
                && PLACEHOLDER_CLOSING_DATES.contains(day.date());
    }

    @Override
    public List<Candidate> read(Document page, Instant fetchedAt) {
        Element script = page.selectFirst("script#__NEXT_DATA__");
        JsonNode data = script == null ? null : MachineData.parse(script.data());
        JsonNode grant = data == null ? null : data.at("/props/pageProps/grantDetail/fields");
        if (grant == null || !grant.isObject()) {
            return List.of();
        }
        var found = new ArrayList<Candidate>();
        SiteRules.add(found, DataItem.TYPE, "Find a Grant lists grants only", "grant", true);
        text(found, DataItem.NAME, "Name", grant.path("grantName"));
        text(found, DataItem.PROVIDER, "Funder", grant.path("grantFunder"));
        text(found, DataItem.SUMMARY, "Summary", grant.path("grantShortDescription"));
        text(found, DataItem.APPLICATION_URL, "Where to apply", grant.path("grantWebpageUrl"));
        list(found, DataItem.AREAS, "Location", grant.path("grantLocation"));
        list(found, DataItem.LEGAL_STRUCTURES, "Who can apply", grant.path("grantApplicantType"));
        amount(found, grant);
        status(found, grant, LocalDate.ofInstant(fetchedAt, UK));
        return found;
    }

    private static void text(List<Candidate> found, DataItem item, String label, JsonNode text) {
        if (text.isString()) {
            SiteRules.add(found, item, label, text.asString(), true);
        }
    }

    private static void list(List<Candidate> found, DataItem item, String label, JsonNode list) {
        if (!list.isArray()) {
            return;
        }
        List<String> words = list.valueStream()
                .filter(JsonNode::isString)
                .map(one -> PageLine.tidy(one.asString()))
                .filter(one -> !one.isEmpty())
                .toList();
        SiteRules.add(found, item, label, String.join(", ", words), true);
    }

    private static void amount(List<Candidate> found, JsonNode grant) {
        JsonNode least = grant.path("grantMinimumAward");
        JsonNode most = grant.path("grantMaximumAward");
        boolean hasLeast = !least.isMissingNode() && !least.isNull();
        boolean hasMost = !most.isMissingNode() && !most.isNull();
        if (!hasLeast && !hasMost) {
            return;
        }
        Long min = hasLeast ? MachineData.pounds(least) : null;
        Long max = hasMost ? MachineData.pounds(most) : null;
        boolean read = (min != null || !hasLeast)
                && (max != null || !hasMost)
                && (min == null || max == null || min <= max)
                && !(max != null && max == 0);
        String words = "Minimum award: " + (hasLeast ? least.asString("") : "not given") + ", maximum award: "
                + (hasMost ? most.asString("") : "not given");
        found.add(new Candidate(DataItem.AMOUNT, true, read ? new Value.Amount(min, max) : null, words));
    }

    // Worked out from the dates the grant opens and closes, on the day the page was fetched.
    private static void status(List<Candidate> found, JsonNode grant, LocalDate fetchedOn) {
        JsonNode opening = grant.path("grantApplicationOpenDate");
        JsonNode closing = grant.path("grantApplicationCloseDate");
        LocalDate opens = day(opening);
        LocalDate closes = day(closing);
        if (opens == null || closes == null || opens.isAfter(closes)) {
            return;
        }
        // As the data gives them. The closing time is the minute after the grant closes.
        String words = "Application open date: " + opening.asString() + ", close date: " + closing.asString();
        if (fetchedOn.isBefore(opens)) {
            found.add(new Candidate(DataItem.STATUS, true, new Value.Text("pre-launch"), words));
        } else if (fetchedOn.isBefore(closes)) {
            found.add(new Candidate(DataItem.STATUS, true, new Value.Text("open"), words));
        }
        // Closed, but the data does not say whether for good or until another round.
    }

    private static @Nullable LocalDate day(JsonNode date) {
        if (!date.isString() || !ISO_DAY.matcher(date.asString()).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(date.asString().substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
