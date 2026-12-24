package uk.gov.business.fundingvalidator.fundingdata;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * A sector a scheme can be for, from the funding data API's lists. A scheme gives its sectors by code.
 *
 * @param name the sector in words, such as "Agriculture, Forestry and Fishing"
 */
public record Sector(String code, String name) {

    /** Reads the sectors from the API's lists. There are none if the lists do not give them. */
    public static List<Sector> listOf(JsonNode lists) {
        var sectors = new ArrayList<Sector>();
        for (JsonNode sector : lists.path("sectors")) {
            if (sector.path("code").isString() && sector.path("name").isString()) {
                sectors.add(new Sector(
                        sector.get("code").asString(), sector.get("name").asString()));
            }
        }
        return List.copyOf(sectors);
    }
}
