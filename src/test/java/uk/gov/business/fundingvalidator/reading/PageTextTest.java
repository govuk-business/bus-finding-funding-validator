package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import uk.gov.business.fundingvalidator.page.Copies;

class PageTextTest {

    @Test
    void givesTheLinesPersonWouldReadAsThePagesOwn() {
        String copy = Copies.of("""
                <html><head><title>Growth Grant - Example Council</title><script>var a = "£1";</script></head><body>
                <nav><a href="/">Home</a> <a href="/bins">Bins</a></nav>
                <main><h1>Growth Grant</h1>
                <p>Grants of <b>up to £25,000</b>
                   for small firms.</p>
                <ul><li>Based in Wales</li><li>Trading for a year</li></ul></main>
                <footer>Example Council 2026</footer></body></html>""", "https://funding.example/growth-grant");

        assertThat(PageText.of(copy)).isEqualTo("""
                        Growth Grant
                        Grants of up to £25,000 for small firms.
                        Based in Wales
                        Trading for a year""");
    }

    @Test
    void pageWithNoWordsGivesNone() {
        assertThat(PageText.of(Copies.of("<html><body></body></html>", "https://funding.example/empty")))
                .isEmpty();
    }
}
