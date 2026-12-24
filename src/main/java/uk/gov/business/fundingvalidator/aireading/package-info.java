/**
 * The AI reader: a second reader of a page, beside the code in the reading package. It suggests values for a person to
 * check, and code checks every suggestion against the page before a draft can hold it. It reads one page that the
 * validator already has. It fetches nothing and knows nothing of the database.
 *
 * <p>In this package a value is never null unless it is marked {@code @Nullable}.
 */
@NullMarked
package uk.gov.business.fundingvalidator.aireading;

import org.jspecify.annotations.NullMarked;
