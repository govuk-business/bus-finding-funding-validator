package uk.gov.business.fundingvalidator.fundingdata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The published format of a scheme, as the funding data API's specification describes it.
 *
 * @param properties each data item, under its name in the API, in the order the API gives them
 * @param required the data items a scheme must have before it can be published
 */
public record SchemeFormat(Map<String, Property> properties, Set<String> required) {

    /** What kind of value a data item holds. */
    public enum Kind {
        TEXT,
        /** A web address. */
        ADDRESS,
        DATE,
        WHOLE_NUMBER,
        YES_OR_NO,
        /** Values from one of the API's lists. */
        LIST,
        /** Where a scheme is available, from the API's list of areas. */
        AREAS,
        /** How much a business can get. */
        AMOUNT,
        /** Anything else. Code gives it no value. */
        OTHER
    }

    /**
     * @param allowed the only values it can have, if the API says so. Otherwise empty
     * @param pattern the pattern a text must match, if the API gives one
     * @param forType the type of funding it is only for, if it is only for one
     */
    public record Property(
            String name,
            Kind kind,
            List<String> allowed,
            @Nullable String pattern,
            @Nullable String forType) {}

    private static final String SCHEMAS = "/components/schemas/";

    /**
     * Reads the format from the API's specification.
     *
     * @throws FundingDataNotAvailableException if the specification does not describe a scheme
     */
    public static SchemeFormat of(JsonNode specification) {
        JsonNode scheme = specification.at(SCHEMAS + "Scheme");
        JsonNode properties = scheme.path("properties");
        if (!properties.isObject() || properties.isEmpty()) {
            throw new FundingDataNotAvailableException(
                    "The funding data API's specification does not describe a scheme");
        }
        var format = new LinkedHashMap<String, Property>();
        for (Map.Entry<String, JsonNode> property : properties.properties()) {
            // One that the API alone sets is not something to find on a page, or for a person to answer.
            if (!property.getValue().path("readOnly").asBoolean(false)) {
                format.put(property.getKey(), property(property.getKey(), property.getValue()));
            }
        }
        var required = new LinkedHashSet<String>();
        for (JsonNode name : scheme.path("required")) {
            if (format.containsKey(name.asString())) {
                required.add(name.asString());
            }
        }
        return new SchemeFormat(format, required);
    }

    private static Property property(String name, JsonNode schema) {
        var allowed = new ArrayList<String>();
        for (JsonNode value : schema.path("enum")) {
            if (value.isString()) {
                allowed.add(value.asString());
            }
        }
        return new Property(
                name,
                kind(schema),
                List.copyOf(allowed),
                schema.path("pattern").isString() ? schema.path("pattern").asString() : null,
                schema.path("x-for-type").isString() ? schema.path("x-for-type").asString() : null);
    }

    private static Kind kind(JsonNode schema) {
        for (JsonNode choice : schema.path("oneOf")) {
            String reference = choice.path("$ref").asString("");
            if (reference.equals("#" + SCHEMAS + "Areas")) {
                return Kind.AREAS;
            }
            if (reference.equals("#" + SCHEMAS + "Amount")) {
                return Kind.AMOUNT;
            }
        }
        Set<String> types = new LinkedHashSet<>();
        JsonNode type = schema.path("type");
        if (type.isString()) {
            types.add(type.asString());
        }
        for (JsonNode one : type) {
            types.add(one.asString());
        }
        String format = schema.path("format").asString("");
        if (types.contains("array")) {
            return Kind.LIST;
        }
        if (types.contains("boolean")) {
            return Kind.YES_OR_NO;
        }
        if (types.contains("integer")) {
            return Kind.WHOLE_NUMBER;
        }
        if (types.contains("string")) {
            return switch (format) {
                case "date" -> Kind.DATE;
                case "uri" -> Kind.ADDRESS;
                default -> Kind.TEXT;
            };
        }
        return Kind.OTHER;
    }
}
