package uk.gov.business.fundingvalidator.reading;

import java.util.Set;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * A part of a page for a person to read, because it deals with something that needs judgement.
 *
 * @param mayAnswer the data items it may help to decide
 * @param evidence its words, and where they came from
 */
public record PagePart(String heading, Set<DataItem> mayAnswer, Evidence evidence) {}
