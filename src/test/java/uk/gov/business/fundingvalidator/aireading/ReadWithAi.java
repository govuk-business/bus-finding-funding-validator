package uk.gov.business.fundingvalidator.aireading;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.page.Copies;
import uk.gov.business.fundingvalidator.reading.PageText;

/**
 * Asks a real model to read pages from files, and prints what stands once code has checked it. It costs money, so only
 * scripts/read-with-ai.sh runs it. It is not a test, and is not in the validator that is deployed.
 */
final class ReadWithAi {

    // What is right for one of the made-up pages is printed below what the model said.
    private static final Path MADE_UP = Path.of("test-set/made-up");
    private static final String ADDRESS = "https://www.example.org";

    private ReadWithAi() {}

    public static void main(String[] files) throws Exception {
        boolean gemini = setting("AI_READER", "anthropic").equals("gemini");
        String keyName = gemini ? "GEMINI_API_KEY" : "ANTHROPIC_API_KEY";
        String key = setting(keyName, "");
        if (key.isEmpty() || files.length == 0) {
            System.err.println("Set " + keyName + ", and give one page or more");
            System.exit(1);
        }
        Duration timeLimit = Duration.ofSeconds(45);
        List<Sector> sectors = StandInFundingData.real().sectors();
        long cost = 0;
        int notRead = 0;
        var json = JsonMapper.builder().build();
        AiReader reader = gemini
                ? new GeminiAiReader(key, setting("GEMINI_MODEL", GeminiAiReader.USUAL_MODEL), timeLimit, json)
                : new AnthropicAiReader(
                        key, setting("ANTHROPIC_MODEL", AnthropicAiReader.USUAL_MODEL), timeLimit, json);
        try {
            for (String file : files) {
                Path path = Path.of(file);
                String text = PageText.of(Copies.of(Files.readString(path), ADDRESS));
                System.out.println("\n" + path.getFileName());
                long started = System.nanoTime();
                try {
                    AiAnswer answer = reader.read(new AiRequest(text, sectors));
                    cost += answer.costMicrodollars();
                    print("The model", answer.reply(), text, sectors);
                    System.out.printf(
                            "  %s, %.1f seconds, request %d, reply %d, %.2f US cents%n",
                            answer.model(),
                            (System.nanoTime() - started) / 1e9,
                            answer.requestSize(),
                            answer.replySize(),
                            answer.costMicrodollars() / 1e4);
                } catch (AiNotReadException e) {
                    cost += e.costMicrodollars();
                    notRead++;
                    System.out.println("  Not read: " + e.why().code() + ". " + e.getMessage());
                }
                AiReply right = rightAnswer(path);
                if (right != null) {
                    print("Right answer", right, text, sectors);
                }
            }
        } finally {
            ((AutoCloseable) reader).close();
        }
        System.out.printf("%n%d pages, %d not read, %.2f US cents in all%n", files.length, notRead, cost / 1e4);
    }

    private static @Nullable AiReply rightAnswer(Path file) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        if (folder == null || !folder.equals(MADE_UP.toAbsolutePath())) {
            return null;
        }
        Map<String, MadeUpPagesTest.RightAnswer> answers = MadeUpPagesTest.answers();
        var answer = answers.get(file.getFileName().toString().replace(".html", ""));
        return answer == null ? null : answer.reply();
    }

    private static void print(String who, AiReply reply, String text, List<Sector> sectors) {
        AiSuggestions stands = AiReplyCheck.check(reply, text, ADDRESS, Instant.now(), sectors);
        System.out.println("  " + who + ": " + stands.pageKind().code());
        if (stands.pageKind() == AiPageKind.ONE_SCHEME) {
            print("amount", stands.amount());
            print("areas", stands.areas());
            print("sectors", stands.sectors());
        }
        if (stands.notOnPage() + stands.notOnList() > 0) {
            System.out.printf(
                    "    left out: %d not on the page, %d not on the list%n", stands.notOnPage(), stands.notOnList());
        }
    }

    private static void print(String name, AiSuggestions.Item item) {
        String found = item.said() == AiSaid.GIVEN
                ? item.found().stream()
                        .map(one -> one.value() + " from \""
                                + one.evidence().getFirst().text() + "\"")
                        .collect(Collectors.joining("\n      ", "\n      ", ""))
                : item.words() == null ? "" : " \"" + item.words() + "\"";
        System.out.println("    " + name + ": " + item.said().code() + found);
    }

    private static String setting(String name, String otherwise) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? otherwise : value.strip();
    }
}
