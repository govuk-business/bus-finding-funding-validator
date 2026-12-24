package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.reading.Value;

@DisplayName("The made-up AI reader")
class MadeUpAiReaderTest {

    private static final List<Sector> SECTORS = StandInFundingData.real().sectors();
    private static final String PAGE = """
            Growth Grant
            Grants of £5,000 to £25,000 for small firms.
            Other grants of up to £100,000 are for larger firms.
            For businesses in Wales and in England.
            It supports manufacturing and the life sciences, among other things.
            Manufacturing firms get priority.""";

    private final MadeUpAiReader reader = new MadeUpAiReader();

    @Test
    void givesReplyInTheSetFormatFromFixedRules() {
        var answer = reader.read(new AiRequest(PAGE, SECTORS));
        var reply = answer.reply();

        assertThat(answer.model()).isEqualTo("made-up");
        assertThat(answer.instructionsVersion()).isNotBlank();
        assertThat(answer.requestSize()).isZero();
        assertThat(answer.replySize()).isZero();
        assertThat(reply.pageKind()).isEqualTo(AiPageKind.ONE_SCHEME);
        assertThat(reply.pageKindWords()).isEqualTo("Growth Grant");
        assertThat(reply.amount())
                .isEqualTo(new AiReply.Amount(
                        AiSaid.GIVEN, 5000L, 25000L, "Grants of £5,000 to £25,000 for small firms."));
        assertThat(reply.areas())
                .isEqualTo(new AiReply.Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new AiReply.Place("England", "For businesses in Wales and in England."),
                                new AiReply.Place("Wales", "For businesses in Wales and in England."))));
        assertThat(reply.sectors())
                .isEqualTo(new AiReply.Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new AiReply.SectorValue(
                                        "life-sciences",
                                        "It supports manufacturing and the life sciences, among other things."),
                                new AiReply.SectorValue(
                                        "manufacturing",
                                        "It supports manufacturing and the life sciences, among other things."))));
    }

    @Test
    void samePageAlwaysGivesTheSameReply() {
        assertThat(reader.read(new AiRequest(PAGE, SECTORS))).isEqualTo(reader.read(new AiRequest(PAGE, SECTORS)));
    }

    @Test
    void everythingItSuggestsPassesTheChecks() {
        var reply = reader.read(new AiRequest(PAGE, SECTORS)).reply();

        var checked = AiReplyCheck.check(reply, PAGE, "https://funding.example/grant", Instant.EPOCH, SECTORS);

        assertThat(checked.notOnPage()).isZero();
        assertThat(checked.notOnList()).isZero();
        assertThat(checked.amount().found().getFirst().value()).isEqualTo(new Value.Amount(5000L, 25000L));
        assertThat(checked.areas().found()).hasSize(2);
        assertThat(checked.sectors().found()).hasSize(2);
    }

    @Test
    void oneAmountIsTakenAsTheMost() {
        var reply = read("Start-up Loan\nBorrow up to £25,000 over five years.");

        assertThat(reply.amount())
                .isEqualTo(new AiReply.Amount(AiSaid.GIVEN, null, 25000L, "Borrow up to £25,000 over five years."));
    }

    @Test
    void pageSaysWhereThereIsNoLimit() {
        var reply = read("""
                Growth Grant
                Open to firms anywhere in the UK, and in any sector.
                Firms in Wales and in manufacturing have applied before.""");

        assertThat(reply.areas())
                .isEqualTo(new AiReply.Areas(
                        AiSaid.NO_LIMIT, "Open to firms anywhere in the UK, and in any sector.", List.of()));
        assertThat(reply.sectors())
                .isEqualTo(new AiReply.Sectors(
                        AiSaid.NO_LIMIT, "Open to firms anywhere in the UK, and in any sector.", List.of()));
    }

    @Test
    void pageThatDoesNotSayGivesNotSaid() {
        var reply = read("Growth Grant\nApply by the end of March.");

        assertThat(reply.pageKind()).isEqualTo(AiPageKind.ONE_SCHEME);
        assertThat(reply.amount()).isEqualTo(new AiReply.Amount(AiSaid.NOT_SAID, null, null, null));
        assertThat(reply.areas()).isEqualTo(new AiReply.Areas(AiSaid.NOT_SAID, null, List.of()));
        assertThat(reply.sectors()).isEqualTo(new AiReply.Sectors(AiSaid.NOT_SAID, null, List.of()));
    }

    @Test
    void pageWhoseFirstLineIsAboutSeveralIsListOfSchemes() {
        var reply = read("Grants and loans for businesses\nGrowth Grant: up to £25,000\nStart-up Loan: up to £10,000");

        assertThat(reply.pageKind()).isEqualTo(AiPageKind.SEVERAL_SCHEMES);
        assertThat(reply.pageKindWords()).isEqualTo("Grants and loans for businesses");
    }

    @Test
    void pageWithNothingAboutFundingIsNotFunding() {
        var reply = read("Bin collections\nYour bins are collected every Tuesday.");
        var empty = read("");

        assertThat(reply.pageKind()).isEqualTo(AiPageKind.NOT_FUNDING);
        assertThat(reply.pageKindWords()).isEqualTo("Bin collections");
        assertThat(empty.pageKind()).isEqualTo(AiPageKind.NOT_FUNDING);
        assertThat(empty.pageKindWords()).isNull();
    }

    @Test
    void sectorCalledOtherIsNeverSuggested() {
        var reply = read("Growth Grant\nFor construction and other trades.");

        assertThat(reply.sectors().values())
                .containsExactly(new AiReply.SectorValue("construction", "For construction and other trades."));
    }

    @Test
    void lineTooLongToBeTheWordsForValueIsNotRead() {
        String line = "Grants of up to £25,000. " + "More about the grant. ".repeat(30);

        var reply = read("Growth Grant\n" + line + "\nLoans of up to £10,000 as well.");

        assertThat(reply.amount().sentence()).isEqualTo("Loans of up to £10,000 as well.");
    }

    private AiReply read(String page) {
        return reader.read(new AiRequest(page, SECTORS)).reply();
    }
}
