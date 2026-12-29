package uk.gov.business.fundingvalidator.aireading;

/** The AI reader when it is switched off, which it is unless a setting says otherwise. It reads nothing. */
public final class SwitchedOffAiReader implements AiReader {

    @Override
    public String name() {
        return "off";
    }

    @Override
    public boolean switchedOn() {
        return false;
    }

    @Override
    public AiAnswer read(AiRequest request) {
        throw new IllegalStateException("The AI reader is switched off");
    }
}
