package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;

@DisplayName("The set format of the AI reader's reply")
class AiReplyTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void replyIsKeptAsJsonAndReadBackUnchanged() {
        var reply = new AiReply(
                AiPageKind.ONE_SCHEME,
                "Growth Grant",
                new AiReply.Amount(AiSaid.GIVEN, 5000L, null, "From £5,000"),
                new AiReply.Areas(AiSaid.NO_LIMIT, "Anywhere in the UK", List.of()),
                new AiReply.Sectors(
                        AiSaid.GIVEN, null, List.of(new AiReply.SectorValue("manufacturing", "For manufacturers"))));

        String kept = JSON.writeValueAsString(reply);

        assertThat(kept)
                .contains("\"pageKind\":\"one-scheme\"")
                .contains("\"said\":\"given\"")
                .contains("\"said\":\"no-limit\"");
        assertThat(JSON.readValue(kept, AiReply.class)).isEqualTo(reply);
    }

    @Test
    void listThatIsLeftOutIsEmpty() {
        var reply = JSON.readValue("""
                {"pageKind":"several-schemes","amount":{"said":"not-said"},"areas":{"said":"not-said"},
                 "sectors":{"said":"not-said"}}""", AiReply.class);

        assertThat(reply.pageKind()).isEqualTo(AiPageKind.SEVERAL_SCHEMES);
        assertThat(reply.pageKindWords()).isNull();
        assertThat(reply.areas().places()).isEmpty();
        assertThat(reply.sectors().values()).isEmpty();
    }

    @Test
    void replyThatLacksPartIsNotInTheSetFormat() {
        assertThatThrownBy(() -> new AiReply(AiPageKind.ONE_SCHEME, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The reply is not in the set format: it does not give the amount");
        assertThatThrownBy(() -> new AiReply.Areas(null, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whether the page gives the areas");
        assertThatThrownBy(() -> JSON.readValue("{\"pageKind\":\"one-scheme\"}", AiReply.class))
                .isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> JSON.readValue(
                        "{\"pageKind\":\"a-poem\",\"amount\":{\"said\":\"not-said\"},\"areas\":{\"said\":\"not-said\"},"
                                + "\"sectors\":{\"said\":\"not-said\"}}",
                        AiReply.class))
                .isInstanceOf(JacksonException.class);
    }
}
