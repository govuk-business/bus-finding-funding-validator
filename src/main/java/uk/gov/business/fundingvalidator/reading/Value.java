package uk.gov.business.fundingvalidator.reading;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** A value that was read, in the form that its data item needs. */
public sealed interface Value {

    /** Words as the page has them. They have not been matched to any list of allowed values. */
    record Text(String text) implements Value {}

    /** Pounds. Either end is null if the page gives only the other. */
    record Amount(@Nullable Long min, @Nullable Long max) implements Value {}

    record Day(LocalDate date) implements Value {}
}
