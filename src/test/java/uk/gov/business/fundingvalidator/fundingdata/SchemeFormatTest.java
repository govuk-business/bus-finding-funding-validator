package uk.gov.business.fundingvalidator.fundingdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat.Kind;

// Read from the funding data API's real specification, so this fails if the API changes how it describes a scheme.
class SchemeFormatTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemeFormat FORMAT = SchemeFormat.of(StandInFundingData.specification());

    @Test
    void eachDataItemHasTheKindOfValueTheApiTakes() {
        var kinds = new LinkedHashMap<String, Kind>();
        FORMAT.properties().forEach((name, property) -> kinds.put(name, property.kind()));

        assertThat(kinds)
                .containsExactlyEntriesOf(ordered(
                        "id",
                        Kind.TEXT,
                        "type",
                        Kind.TEXT,
                        "name",
                        Kind.TEXT,
                        "provider",
                        Kind.TEXT,
                        "summary",
                        Kind.TEXT,
                        "whoCanApply",
                        Kind.TEXT,
                        "url",
                        Kind.ADDRESS,
                        "applicationUrl",
                        Kind.ADDRESS,
                        "status",
                        Kind.TEXT,
                        "statusCheckedOn",
                        Kind.DATE,
                        "replacedBy",
                        Kind.TEXT,
                        "nextRound",
                        Kind.TEXT,
                        "checkedOn",
                        Kind.DATE,
                        "reviewBy",
                        Kind.DATE,
                        "areas",
                        Kind.AREAS,
                        "amount",
                        Kind.AMOUNT,
                        "sectors",
                        Kind.LIST,
                        "purposes",
                        Kind.LIST,
                        "businessStages",
                        Kind.LIST,
                        "legalStructures",
                        Kind.LIST,
                        "spendTypes",
                        Kind.LIST,
                        "closesOn",
                        Kind.DATE,
                        "supportSpeed",
                        Kind.TEXT,
                        "decisionTime",
                        Kind.TEXT,
                        "matchFundingRequired",
                        Kind.YES_OR_NO,
                        "matchFundingPercent",
                        Kind.WHOLE_NUMBER,
                        "premisesRequired",
                        Kind.YES_OR_NO,
                        "premisesTenure",
                        Kind.TEXT,
                        "interestRate",
                        Kind.TEXT,
                        "repaymentTerm",
                        Kind.TEXT,
                        "fees",
                        Kind.TEXT,
                        "contribution",
                        Kind.TEXT,
                        "paidInArrears",
                        Kind.YES_OR_NO,
                        "subsidyControlApplies",
                        Kind.YES_OR_NO,
                        "investmentType",
                        Kind.TEXT,
                        "ownershipExchangeRequired",
                        Kind.YES_OR_NO,
                        "followOnInvestmentAvailable",
                        Kind.YES_OR_NO,
                        "eligibility",
                        Kind.LIST));
    }

    @Test
    void requiredItemsAreThoseTheApiRequires() {
        assertThat(FORMAT.required())
                .containsExactlyInAnyOrder(
                        "checkedOn", "eligibility", "id", "name", "provider", "status", "summary", "type", "url");
    }

    @Test
    void allowedValuesPatternAndTypeAreKept() {
        var properties = FORMAT.properties();

        assertThat(properties.get("type").allowed()).containsExactly("loan", "grant", "equity");
        // Null is allowed, but is not a value to match.
        assertThat(properties.get("premisesTenure").allowed()).containsExactly("own", "rent", "either");
        assertThat(properties.get("name").allowed()).isEmpty();
        assertThat(properties.get("id").pattern()).isEqualTo("^[a-z0-9]+([_-][a-z0-9]+)*$");
        assertThat(properties.get("name").pattern()).isNull();
        assertThat(properties.values())
                .filteredOn(property -> property.forType() != null)
                .extracting(property -> property.name() + "=" + property.forType())
                .containsExactly(
                        "interestRate=loan",
                        "repaymentTerm=loan",
                        "fees=loan",
                        "contribution=grant",
                        "paidInArrears=grant",
                        "subsidyControlApplies=grant",
                        "investmentType=equity",
                        "ownershipExchangeRequired=equity",
                        "followOnInvestmentAvailable=equity");
    }

    @Test
    void valueOfAnotherKindIsOther() {
        var specification = JSON.readTree("""
                {"components": {"schemas": {"Scheme": {"properties": {
                  "contact": {"type": "object"}, "logo": {"oneOf": [{"$ref": "#/components/schemas/Logo"}]}}}}}}""");

        assertThat(SchemeFormat.of(specification).properties().values())
                .extracting(SchemeFormat.Property::kind)
                .containsOnly(Kind.OTHER);
    }

    @Test
    void specificationWithoutSchemeIsNotUsed() {
        for (String specification : new String[] {
            "{}",
            "{\"components\": {\"schemas\": {\"Scheme\": {\"properties\": {}}}}}",
            "{\"components\": {\"schemas\": {\"Scheme\": {\"properties\": []}}}}"
        }) {
            assertThatThrownBy(() -> SchemeFormat.of(JSON.readTree(specification)))
                    .isInstanceOf(FundingDataNotAvailableException.class)
                    .hasMessage("The funding data API's specification does not describe a scheme");
        }
    }

    @Test
    void specificationIsNotChangedByReadingIt() {
        var specification = (ObjectNode) StandInFundingData.specification();
        String before = specification.toString();

        SchemeFormat.of(specification);

        assertThat(specification).hasToString(before);
    }

    private static Map<String, Kind> ordered(Object... namesAndKinds) {
        var map = new LinkedHashMap<String, Kind>();
        for (int i = 0; i < namesAndKinds.length; i += 2) {
            map.put((String) namesAndKinds[i], (Kind) namesAndKinds[i + 1]);
        }
        return map;
    }

    @Test
    void whatOnlyTheApiSetsIsNotPartOfTheFormat() {
        var specification = StandInFundingData.specification();
        var properties = (ObjectNode) specification.at("/components/schemas/Scheme/properties");
        properties
                .putObject("pageUnchangedOn")
                .put("format", "date")
                .put("readOnly", true)
                .putArray("type")
                .add("string")
                .add("null");

        ((ArrayNode) specification.at("/components/schemas/Scheme/required")).add("pageUnchangedOn");

        var format = SchemeFormat.of(specification);

        assertThat(format.properties()).doesNotContainKey("pageUnchangedOn").containsKey("checkedOn");
        assertThat(format.required()).doesNotContain("pageUnchangedOn").contains("checkedOn");
    }
}
