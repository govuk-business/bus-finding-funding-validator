package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SwitchedOffAiReaderTest {

    @Test
    void saysItIsSwitchedOffAndReadsNothing() {
        var reader = new SwitchedOffAiReader();

        assertThat(reader.switchedOn()).isFalse();
        assertThatThrownBy(() -> reader.read(new AiRequest("Growth Grant: up to £25,000", List.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The AI reader is switched off");
    }

    @Test
    void anyOtherReaderIsSwitchedOnUnlessItSaysOtherwise() {
        assertThat(new MadeUpAiReader().switchedOn()).isTrue();
    }
}
