package uk.gov.business.fundingvalidator.fundingdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

// The real list of areas, taken from the funding data API.
class AreaListTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AreaList AREAS = AreaList.of(StandInFundingData.lists());

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", textBlock = """
                    Wales                                    | {"countries":["Wales"]}
                    england,  scotland                       | {"countries":["England","Scotland"]}
                    NORTH   EAST                             | {"regions":["North East"]}
                    North East and North West                | {"regions":["North East","North West"]}
                    England AND Wales                        | {"countries":["England","Wales"]}
                    London, and South East                   | {"regions":["London","South East"]}
                    Redcar and Cleveland                     | {"localAuthorities":["E06000003"]}
                    Bath and North East Somerset             | {"localAuthorities":["E06000022"]}
                    Darlington and Darlington                | {"localAuthorities":["E06000005"]}
                    England, North East, Hartlepool          | {"countries":["England"],"regions":["North East"],"localAuthorities":["E06000001"]}
                    Cambridgeshire                           | {"localAuthorities":["E07000008","E07000009","E07000010","E07000011","E07000012"]}
                    Bournemouth, Christchurch and Poole      | {"localAuthorities":["E06000058"]}
                    North East England                       | none
                    Hartlepool and somewhere else            | none
                    Darlington, the Tees Valley              | none
                    ' , and '                                | none
                    ''                                       | none
                    """)
    void areasAreReadOnlyWhereEachIsNamedInFull(String words, @Nullable String scheme) {
        var match = AREAS.match(words);

        if (scheme == null) {
            assertThat(match).isEmpty();
        } else {
            assertThat(match).hasValueSatisfying(areas -> assertThat(areas).hasToString(scheme));
        }
    }

    @Test
    void areaWithoutCodeNameOrLevelIsLeftOut() {
        var areas = AreaList.of(JSON.readTree("""
                {"areas": [
                  {"code": "E12000001", "name": "North East", "level": "region"},
                  {"name": "North West", "level": "region"},
                  {"code": "E12000003", "level": "region"},
                  {"code": "E12000004", "name": "East Midlands"}]}"""));

        assertThat(areas.match("North East")).isPresent();
        assertThat(areas.match("North West")).isEmpty();
        assertThat(areas.match("East Midlands")).isEmpty();
    }

    @Test
    void listsWithNoAreasAreNotUsed() {
        for (String lists : new String[] {"{}", "{\"areas\": []}", "{\"areas\": [{\"name\": \"Wales\"}]}"}) {
            assertThatThrownBy(() -> AreaList.of(JSON.readTree(lists)))
                    .isInstanceOf(FundingDataNotAvailableException.class)
                    .hasMessage("The funding data API's lists have no areas");
        }
    }
}
