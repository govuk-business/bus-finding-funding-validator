package uk.gov.business.fundingvalidator.config;

import static java.util.Objects.requireNonNull;

import java.time.Period;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How pages are fetched from outside sites, and how long their copies are kept.
 *
 * @param contact how the owner of a site can reach us: a secure web address or an email address. Without one the
 *     validator starts, but fetches nothing
 * @param copiesKeptFor how long the copy of a page is kept, for example {@code P90D} for 90 days. What is removed
 *     cannot be put back, so the validator does not start if this is missing or is less than a day
 * @param draftCopiesKeptFor how long the copy of a page that is part of a draft is kept, whether or not the draft has
 *     been decided. The same rules apply
 */
@ConfigurationProperties("funding-validator.pages")
public record PageProperties(
        @Nullable String contact,
        @Nullable Period copiesKeptFor,
        @Nullable Period draftCopiesKeptFor) {

    // It is sent in a header, so nothing else is let through.
    private static final Pattern CONTACT =
            Pattern.compile("https://[\\w.~/?=&%-]+|[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", Pattern.CASE_INSENSITIVE);

    public PageProperties {
        contact = contact == null ? "" : contact.strip();
        if (!contact.isEmpty() && !CONTACT.matcher(contact).matches()) {
            throw new IllegalArgumentException("SITE_CONTACT must be a secure web address or an email address");
        }
        checkTime(copiesKeptFor, "PAGE_COPIES_KEPT_FOR", "P90D for 90 days");
        checkTime(draftCopiesKeptFor, "DRAFT_PAGE_COPIES_KEPT_FOR", "P30D for 30 days");
    }

    private static void checkTime(@Nullable Period time, String setting, String example) {
        if (time == null || time.isNegative() || (time.toTotalMonths() < 1 && time.getDays() < 1)) {
            throw new IllegalArgumentException(setting + " must be a day or more, for example " + example);
        }
    }

    @Override
    public String contact() {
        return requireNonNull(contact);
    }

    // Spring can give no value, and the validator does not start without one.
    @Override
    public Period copiesKeptFor() {
        return requireNonNull(copiesKeptFor);
    }

    @Override
    public Period draftCopiesKeptFor() {
        return requireNonNull(draftCopiesKeptFor);
    }
}
