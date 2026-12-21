package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PageCopyTest {

    private static final int MOST = 2 * PageLimits.USUAL.bytes();
    private static final URI ADDRESS = URI.create("https://funding.example/grants/one");

    @Test
    void whatSaysWhatTheTextIsIsKept() throws IOException {
        var page = Jsoup.parse(copy("""
                <html lang="en"><head><title>Growth Grant</title>
                <meta name="description" content="A grant for growth"></head>
                <body><h1 class="title">Growth Grant</h1><h2 id="who">Who can apply</h2>
                <ul><li>Small businesses</li></ul>
                <table><tr><th scope="row">Closing date</th><td><time datetime="2027-02-01">1 February</time></td></tr></table>
                <a href="../apply?x=1">Apply</a></body></html>""").markup());

        assertThat(page.title()).isEqualTo("Growth Grant");
        assertThat(page.select("meta[name=description]").attr("content")).isEqualTo("A grant for growth");
        assertThat(page.select("h1.title").text()).isEqualTo("Growth Grant");
        assertThat(page.select("h2#who + ul > li").text()).isEqualTo("Small businesses");
        assertThat(page.select("th[scope=row] + td time").attr("datetime")).isEqualTo("2027-02-01");
        assertThat(page.select("a").attr("href")).isEqualTo("https://funding.example/apply?x=1");
    }

    @Test
    void scriptsStylesImagesAndCommentsAreTakenOut() throws IOException {
        var copy = copy("""
                <head><style>TAKEN</style><link rel="stylesheet" href="/TAKEN.css"><script>TAKEN()</script>
                <script type="module">TAKEN()</script></head>
                <body style="TAKEN" onload="TAKEN()" data-person="TAKEN"><!-- TAKEN -->
                <img src="/TAKEN.png" alt="TAKEN"><svg><text>TAKEN</text></svg><iframe src="/TAKEN"></iframe>
                <input value="TAKEN"><a href="javascript:TAKEN()" title="TAKEN">Kept</a></body>""");

        assertThat(copy.markup()).doesNotContain("TAKEN").contains("<a>Kept</a>");
        assertThat(copy.text()).isEqualTo("Kept");
    }

    @Test
    void dataForMachinesIsKeptWithoutContactDetails() throws IOException {
        var data = Jsoup.parse(copy("""
                        <script type="application/ld+json">{"name": "Growth Grant", "amount": 5000,
                        "email": "sam@funding.example", "other": "sam\\u0040funding.example", "telephone": "01632 960123"}</script>
                        <script id="data" type="application/json">{"html": "<a href=\\"mailto:sam@funding.example\\">"}</script>
                        <p>Text</p>""").markup()).select("script");

        assertThat(data).hasSize(2);
        assertThat(data.get(0).data())
                .contains("\"name\": \"Growth Grant\", \"amount\": 5000", "[telephone number removed]")
                .doesNotContain("sam", "960123");
        assertThat(data.get(1).data()).doesNotContain("sam");
    }

    @Test
    void noContactDetailIsLeftAnywhereInTheCopy() throws IOException {
        for (String html : List.of(
                "<p>Contact sam@funding.example</p>",
                "<p>Contact <a href='mailto:sam@funding.example?subject=Grant'>Sam</a></p>",
                "<a href='tel:+441632960123'>Call</a><a href='sms:01632960123'>Text</a>",
                "<a href='https://wa.me/441632960123'>Message</a>",
                "<a href='https://funding.example/form?to=sam%40funding.example'>Form</a>",
                "<a href='/cdn-cgi/l/email-protection#73616d'>Email</a>",
                "<a href='/cdn-cgi/l/email-protection' data-cfemail='73616d'>Email</a>",
                "<a href='https://web.whatsapp.com/send?phone=441632960123'>Message</a>",
                "<a href='https://t.me/+441632960123'>Message</a>",
                "<a href='https://funding.example/call?tel=%2B441632960123'>Call</a>",
                "<a href='https://funding.example/call/01632960123'>Call</a>",
                "<a href='https://funding.example/?to=sam%40funding%2eexample'>Form</a>",
                "<meta property='og:url' content='https://funding.example/?to=sam%40funding%2Eexample'><p>Text</p>",
                "<script type='application/ld+json'>{\"url\": \"https://funding.example/?tel=%2B441632960123\"}</script>",
                "<noframes>sam@funding.example 01632 960123</noframes><p>Text</p>",
                "<noembed>sam@funding.example 01632 960123</noembed><p>Text</p>",
                "<xmp>sam@funding.example 01632 960123</xmp>",
                "<noscript>sam@funding.example 01632 960123</noscript>",
                "<my-contact>sam@<my-part>funding.example</my-part></my-contact>",
                "<big>01632</big> <tt>960123</tt>",
                "<plaintext>sam@funding.example 01632 960123",
                "<meta name='description' content='Write to sam@funding.example or call 01632 960123'><p>Text</p>",
                "<title>sam@funding.example</title><p>Text</p>",
                "<textarea>sam@funding.example</textarea>",
                "<p>&#115;am&#64;funding.example</p>",
                // Split between tags
                "<p>sam<span>@</span>funding.example</p>",
                "<p>sam@<b>funding</b>.example</p>",
                "<div>Call <b>01632</b> 960 <i>123</i><p>More</p></div>",
                "<p><span>2026</span><span>01632 960123</span></p>")) {
            assertThat(copy(html).markup())
                    .describedAs(html)
                    .doesNotContainIgnoringCase("sam@", "sam%40", "@funding", "960123", "960 123", "73616d", ">123<");
        }
    }

    @Test
    void namesOfPeopleAreRemovedWhereThePageShowsThatTheyAre() throws IOException {
        for (String html : List.of(
                "<p>Key contact: Jane Smith</p>",
                "<p><strong>Contact name</strong><span>Jane Smith</span></p>",
                "<p>Contact: <b>Jane</b> <i>Smith</i></p>",
                "<dl><dt>Contact</dt><dd>Jane Smith</dd></dl>",
                "<table><tr><th>Key contact</th><td>Jane Smith, Grants Manager</td></tr></table>",
                "<h3>Contact us</h3><p>Jane Smith</p>",
                "<div><h3>Jane Smith</h3><p>Grants Manager</p><p>North East Growth Hub</p><p>jane@funding.example</p></div>",
                "<a href='mailto:jane@funding.example'>Jane Smith</a>",
                "<a href='tel:01632960123'>Call Jane Smith</a>",
                "<a href='https://wa.me/441632960123'>Jane Smith</a>",
                "<table><tr><td>Jane Smith</td><td>Grants Manager</td><td>jane@funding.example</td></tr></table>",
                "<p><strong>Jane Smith</strong> <span>Grants Manager</span> <a href='mailto:jane@funding.example'>Email</a></p>",
                "<p>Jane Smith <a href='mailto:jane@funding.example'>Email</a></p>",
                "<a href='/cdn-cgi/l/email-protection#73'>Jane Smith</a>",
                "<meta name='author' content='Jane Smith'><p>Text</p>",
                "<meta property='article:author' content='Jane Smith'><p>Text</p>",
                "<meta name='description' content='Contact: Jane Smith'><p>Text</p>",
                "<p class='byline'>By <span>Jane Smith</span></p>",
                "<a rel='author' href='/people/1'>Jane Smith</a>",
                "<div itemscope itemtype='https://schema.org/Person'><p><span itemprop='name'>Jane Smith</span></p></div>",
                "<script type='application/ld+json'>{\"author\": {\"@type\": \"Person\", \"name\": \"Jane Smith\"}}</script>",
                "<script type='application/json'>{\"author\": \"Jane Smith\" not finished</script>")) {
            assertThat(copy(html).markup()).describedAs(html).doesNotContain("Jane", "Smith");
        }
    }

    // Each link is inside the one before, with a great deal of text inside them all. If that text were read again for
    // each link it would take far longer than is allowed here, even though the page is not of the greatest size.
    @Test
    void nestedLinksAreNotSlow() {
        for (String tag : List.of("<div href='mailto:a'>", "<a href='mailto:a'><table><td>")) {
            String html = tag.repeat(500) + "+1-".repeat(100_000);
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> copy(html), tag);
        }
    }

    @Test
    void whatIsNotNameOfPersonIsKept() throws IOException {
        for (String html : List.of(
                "<h2>Who Can Apply</h2><p>[Call us on 01632 960123]</p>",
                "<h1>Growth Grant</h1><p>North East Growth Hub</p><p>01632 960123</p>",
                "<h3>Contact us</h3><p>Business Gateway</p><p>01632 960123</p>",
                "<h2>Contact</h2><p>Innovate UK</p>",
                "<h2>Purple Shoots</h2><p>A lender for people starting a business who have been turned down by their own bank"
                        + " and need a small loan</p><p>01632 960123</p>",
                "<dl><dt>Region</dt><dd>Greater Manchester</dd><dt>Email</dt><dd>info@funding.example</dd></dl>",
                "<table><tr><th>Sector</th><td>Clean Energy</td></tr><tr><th>Contact</th><td>info@funding.example</td></tr></table>",
                "<a href='https://wa.me/?text=grant'>Clean Energy</a>",
                "<meta name='author' content='Innovate UK'><p>Text</p>",
                "<p>The Sir John Fisher Foundation</p>")) {
            assertThat(copy(html).markup()).describedAs(html).doesNotContain("[name removed]");
        }
    }

    @Test
    void ordinaryLinksAreKept() throws IOException {
        for (String link : List.of(
                "https://funding.example/resource/12345678901?page=2&from=2027-02-01",
                "https://funding.example/a%20b/%C2%A3500?q=a+b",
                "http://other.example/")) {
            assertThat(Jsoup.parse(copy("<a href='" + link + "'>Link</a>").markup())
                            .select("a")
                            .attr("href"))
                    .isEqualTo(link);
        }
    }

    // A tag that is not known is not trusted, but its words are part of the page.
    @Test
    void wordsInTagThatIsNotKnownAreKeptInPlainOne() throws IOException {
        var copy = copy("<gov-card onclick='x()'><button>Apply</button> <marquee>now</marquee></gov-card>");

        assertThat(copy.markup()).contains("<span><span>Apply</span> <span>now</span></span>");
        assertThat(copy.text()).isEqualTo("Apply now");
    }

    @Test
    void dataIsKnownByItsTypeHoweverThatIsWritten() throws IOException {
        assertThat(copy("<script type='Application/LD+JSON; charset=utf-8'>{\"a\": 1}</script>")
                        .markup())
                .contains("{\"a\": 1}");
    }

    // The first is a few kilobytes that would be added to every link, and the second makes a copy over the limit.
    @Test
    void pageCannotBeWrittenToGiveVeryLargeCopy() throws IOException {
        int size = PageLimits.USUAL.bytes();
        var longBase = "<base href='https://funding.example/" + "a".repeat(size / 2) + "/'>";
        assertTimeoutPreemptively(
                Duration.ofSeconds(30),
                () -> assertThat(Jsoup.parse(copy(longBase + "<a href=x>Link</a>".repeat(50_000))
                                        .markup())
                                .select("a")
                                .first()
                                .attr("href"))
                        .isEqualTo("https://funding.example/grants/x"));

        var base = "<base href='https://funding.example/" + "a".repeat(1900) + "/'>";
        assertThatExceptionOfType(PageTooLargeException.class)
                .isThrownBy(() -> copy(base + "<a href=x>Link</a>".repeat(50_000)));
        assertThatExceptionOfType(PageTooLargeException.class).isThrownBy(() -> copy("a@b.c ".repeat(size / 6)));
    }

    @Test
    void restOfLineIsKeptWhenDetailIsSplitBetweenTags() throws IOException {
        assertThat(copy("<p>Call <b>01632</b> 960 <i>123 or</i> <a href='/a'>apply</a> now</p>")
                        .text())
                .isEqualTo("Call [telephone number removed] or apply now");
    }

    @Test
    void severalDetailsSplitAcrossTheSameTagsAreAllRemoved() throws IOException {
        assertThat(copy("<p>a<b>@x.example, 01632</b><i> 960123, b@</i><b>y</b>.example end</p>")
                        .text())
                .isEqualTo("[email address removed], [telephone number removed], [email address removed] end");
    }

    @Test
    void cellsOfTableAreNotReadAsOneNumber() throws IOException {
        var html = "<table><tr><td>01632</td><td>960</td><td>123</td></tr></table><p>01632</p><p>960123</p>";

        assertThat(copy(html).text()).isEqualTo("01632 960 123 01632 960123");
    }

    @Test
    void fingerprintChangesOnlyWithTheWords() throws IOException {
        var first = copy("<p class='a'>Grants of £500</p>").fingerprint();

        assertThat(first).matches("[0-9a-f]{64}");
        assertThat(copy("<div id='b'><script>1</script><p>Grants  of\n£500</p></div>")
                        .fingerprint())
                .isEqualTo(first);
        assertThat(copy("<p class='a'>Grants of £600</p>").fingerprint()).isNotEqualTo(first);
    }

    @Test
    void charactersAreReadAsTheSiteOrThePageSaysTheyAreWritten() throws IOException {
        byte[] latin = "<p>£5 café</p>".getBytes(StandardCharsets.ISO_8859_1);
        byte[] says = "<meta charset='iso-8859-1'><p>£5 café</p>".getBytes(StandardCharsets.ISO_8859_1);

        assertThat(PageCopy.of(latin, StandardCharsets.ISO_8859_1, ADDRESS, MOST)
                        .text())
                .isEqualTo("£5 café");
        assertThat(PageCopy.of(says, null, ADDRESS, MOST).text()).isEqualTo("£5 café");
        assertThat(copy("<p>£5 café</p>").text()).isEqualTo("£5 café");
    }

    // Each is as large as a page can be, and written to be slow to read. A copy that is too large is given up on, which
    // must be quick too.
    @ParameterizedTest
    @ValueSource(
            strings = {
                "<b>",
                "<b>1</b>",
                "<div>",
                "<p>0<b>1",
                "<a href=x>",
                "&#48;",
                "<!-- -->",
                "<b>a@</b>b.c ",
                "<img>",
                "<script></script>",
                "<x-y>",
                "<xmp></xmp>"
            })
    void pageMadeToBeSlowIsNot(String part) {
        String html = part.repeat(PageLimits.USUAL.bytes() / part.length());
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            try {
                assertThat(copy(html).markup()).hasSizeLessThanOrEqualTo(MOST);
            } catch (PageTooLargeException e) {
                // As good an answer as a copy, for a page like these.
            }
        });
    }

    private static PageCopy copy(String html) throws IOException {
        return PageCopy.of(html.getBytes(StandardCharsets.UTF_8), null, ADDRESS, MOST);
    }
}
