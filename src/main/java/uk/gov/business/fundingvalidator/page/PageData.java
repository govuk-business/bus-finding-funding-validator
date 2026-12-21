package uk.gov.business.fundingvalidator.page;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/** Takes people's names out of the data a page marks up for machines, which often says who wrote the page. */
final class PageData {

    // Numbers are kept exactly as they were written.
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    // Names of values, without capitals or the marks between words. These hold a person's name, whatever it is.
    private static final Set<String> ALWAYS_NAME = Set.of(
            "firstname",
            "forename",
            "givenname",
            "middlename",
            "lastname",
            "surname",
            "familyname",
            "fullname",
            "contactname",
            "contactperson",
            "keycontact",
            "maincontact",
            "leadcontact",
            "authorname",
            "additionalname");
    // These can hold a person or an organisation.
    private static final Set<String> PERSON_OR_ORGANISATION = Set.of(
            "author", "authors", "creator", "editor", "contributor", "byline", "contact", "contacts", "contactpoint");

    // Whether anything has been taken out.
    private boolean changed;

    private PageData() {}

    /** The data without people's names, or nothing if it is not written as it should be and cannot be checked. */
    static Optional<String> withoutNames(String data) {
        try {
            JsonNode node = JSON.readTree(data);
            if (node.isMissingNode()) {
                return Optional.empty();
            }
            var pageData = new PageData();
            JsonNode cleaned = pageData.clean(node, Kind.OTHER);
            // Left exactly as it was if there is nothing to remove. "</" would otherwise end the script it is in.
            return Optional.of(
                    pageData.changed ? JSON.writeValueAsString(cleaned).replace("</", "<\\/") : data);
        } catch (JacksonException | ArithmeticException | IllegalArgumentException e) {
            // The last two are for a number too large for Java to hold.
            return Optional.empty();
        }
    }

    /** What the text of a value could be. */
    private enum Kind {
        NAME,
        PERSON_OR_ORGANISATION,
        OTHER
    }

    private JsonNode clean(JsonNode node, Kind kind) {
        return switch (node) {
            case StringNode text -> StringNode.valueOf(clean(text.asString(), kind));
            case ArrayNode array -> {
                for (int i = 0; i < array.size(); i++) {
                    array.set(i, clean(array.get(i), kind));
                }
                yield array;
            }
            case ObjectNode object -> {
                boolean person = isType(object.get("@type"), "Person");
                // It says that it is something else, such as an organisation, so its name is not a person's.
                boolean other = object.has("@type") && !person && !isType(object.get("@type"), "ContactPoint");
                Kind within = other ? Kind.OTHER : kind;
                for (String key : object.propertyNames().stream().toList()) {
                    object.set(key, clean(object.get(key), kindOf(key, within, person)));
                }
                yield object;
            }
            default -> node;
        };
    }

    private String clean(String text, Kind kind) {
        String cleaned = switch (kind) {
            case NAME -> text.isBlank() ? text : PersonNames.NAME_REMOVED;
            case PERSON_OR_ORGANISATION -> Found.remove(text, PersonNames.findAll(text));
            case OTHER -> PersonNames.remove(text);
        };
        changed |= !cleaned.equals(text);
        return cleaned;
    }

    private static Kind kindOf(String key, Kind parent, boolean person) {
        String plain = key.replaceAll("[^\\p{L}]", "").toLowerCase(Locale.ROOT);
        boolean name = plain.equals("name") || plain.equals("alternatename");
        if (ALWAYS_NAME.contains(plain) || (name && person)) {
            return Kind.NAME;
        }
        return PERSON_OR_ORGANISATION.contains(plain) || (name && parent == Kind.PERSON_OR_ORGANISATION)
                ? Kind.PERSON_OR_ORGANISATION
                : Kind.OTHER;
    }

    private static boolean isType(@Nullable JsonNode type, String name) {
        return switch (type) {
            case null -> false;
            case ArrayNode types -> types.valueStream().anyMatch(one -> isType(one, name));
            default -> type.asString("").endsWith(name);
        };
    }
}
