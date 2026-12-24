package uk.gov.business.fundingvalidator.fundingdata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SectorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void sectorsAreReadFromTheApisLists() {
        assertThat(Sector.listOf(StandInFundingData.lists()))
                .hasSize(30)
                .startsWith(new Sector("administrative-support", "Administrative and Support Service Activities"))
                .contains(new Sector("life-sciences", "Life Sciences"));
    }

    @Test
    void sectorWithoutCodeOrNameIsLeftOut() {
        var lists = JSON.readTree("""
                {"sectors": [{"code": "manufacturing", "name": "Manufacturing"}, {"code": "plastics"},
                             {"name": "Waste Management"}, {"code": 7, "name": "Seven"}]}""");

        assertThat(Sector.listOf(lists)).containsExactly(new Sector("manufacturing", "Manufacturing"));
    }

    @Test
    void listsWithNoSectorsGiveNone() {
        assertThat(Sector.listOf(JSON.readTree("{\"areas\": []}"))).isEmpty();
    }
}
