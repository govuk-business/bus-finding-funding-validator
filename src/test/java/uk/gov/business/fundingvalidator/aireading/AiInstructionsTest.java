package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.fundingdata.Sector;

class AiInstructionsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void formatHasEachPartOfTheReplyAndNoOthers() {
        JsonNode format = format(List.of(new Sector("manufacturing", "Manufacturing")));

        hasTheParts(format, AiReply.class);
        hasTheParts(format.at("/properties/amount"), AiReply.Amount.class);
        hasTheParts(format.at("/properties/areas"), AiReply.Areas.class);
        hasTheParts(format.at("/properties/areas/properties/places/items"), AiReply.Place.class);
        hasTheParts(format.at("/properties/sectors"), AiReply.Sectors.class);
        hasTheParts(format.at("/properties/sectors/properties/values/items"), AiReply.SectorValue.class);
    }

    @Test
    void anySectorCodeCanBeGivenIfThereIsNoList() {
        assertThat(format(List.of())
                        .at("/properties/sectors/properties/values/items/properties/code")
                        .toString())
                .isEqualTo("{\"type\":\"string\"}");
    }

    private static JsonNode format(List<Sector> sectors) {
        return JSON.valueToTree(AiInstructions.format(sectors));
    }

    private static void hasTheParts(JsonNode format, Class<?> record) {
        String[] parts = Arrays.stream(record.getRecordComponents())
                .map(RecordComponent::getName)
                .toArray(String[]::new);
        assertThat(format.path("properties").propertyNames()).containsExactlyInAnyOrder(parts);
        assertThat(format.path("required")).hasSize(parts.length);
        assertThat(format.path("additionalProperties").asBoolean(true)).isFalse();
    }
}
