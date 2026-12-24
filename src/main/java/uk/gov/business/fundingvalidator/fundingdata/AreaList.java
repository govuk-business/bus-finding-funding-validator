package uk.gov.business.fundingvalidator.fundingdata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The areas a scheme can be available in, from the funding data API's lists. A scheme gives its countries and regions
 * by name, and its local authorities by code. A county is given as the districts in it.
 */
public final class AreaList {

    /** @param districts for a county, the codes of the districts in it. Otherwise empty */
    public record Area(String code, String name, String level, List<String> districts) {}

    private final Map<String, Area> byName = new LinkedHashMap<>();

    private AreaList(List<Area> areas) {
        for (Area area : areas) {
            byName.putIfAbsent(key(area.name()), area);
        }
    }

    /**
     * Reads the areas from the API's lists.
     *
     * @throws FundingDataNotAvailableException if the lists have no areas
     */
    public static AreaList of(JsonNode lists) {
        var areas = new ArrayList<Area>();
        for (JsonNode area : lists.path("areas")) {
            var districts = new ArrayList<String>();
            for (JsonNode district : area.path("districts")) {
                districts.add(district.asString());
            }
            if (area.path("code").isString()
                    && area.path("name").isString()
                    && area.path("level").isString()) {
                areas.add(new Area(
                        area.get("code").asString(),
                        area.get("name").asString(),
                        area.get("level").asString(),
                        List.copyOf(districts)));
            }
        }
        if (areas.isEmpty()) {
            throw new FundingDataNotAvailableException("The funding data API's lists have no areas");
        }
        return new AreaList(areas);
    }

    public static AreaList of(List<Area> areas) {
        return new AreaList(areas);
    }

    /**
     * The areas these words name, in the form a scheme gives them. Only where every one of them is the name of an area
     * on the list, written in full. "North East and North West" and "Redcar and Cleveland" are both read, as the second
     * is the name of one area. So is "Bournemouth, Christchurch and Poole".
     */
    public Optional<ObjectNode> match(String words) {
        Area all = byName.get(key(words));
        if (all != null) {
            return Optional.of(asScheme(List.of(all)));
        }
        var areas = new ArrayList<Area>();
        for (String part : words.split(",")) {
            String name = part.strip().replaceFirst("(?i)^and\\s+", "");
            if (name.isEmpty()) {
                continue;
            }
            Area whole = byName.get(key(name));
            if (whole != null) {
                areas.add(whole);
                continue;
            }
            for (String one : name.split("(?i)\\s+and\\s+")) {
                Area area = byName.get(key(one));
                if (area == null) {
                    return Optional.empty();
                }
                areas.add(area);
            }
        }
        return areas.isEmpty() ? Optional.empty() : Optional.of(asScheme(areas));
    }

    private static ObjectNode asScheme(List<Area> areas) {
        Set<String> countries = new LinkedHashSet<>();
        Set<String> regions = new LinkedHashSet<>();
        Set<String> localAuthorities = new LinkedHashSet<>();
        for (Area area : areas) {
            switch (area.level()) {
                case "country" -> countries.add(area.name());
                case "region" -> regions.add(area.name());
                case "county" -> localAuthorities.addAll(area.districts());
                default -> localAuthorities.add(area.code());
            }
        }
        ObjectNode scheme = JsonNodeFactory.instance.objectNode();
        add(scheme, "countries", countries);
        add(scheme, "regions", regions);
        add(scheme, "localAuthorities", localAuthorities);
        return scheme;
    }

    private static void add(ObjectNode scheme, String name, Set<String> values) {
        if (!values.isEmpty()) {
            var list = scheme.putArray(name);
            values.forEach(list::add);
        }
    }

    private static @Nullable String key(@Nullable String name) {
        return name == null ? null : name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
