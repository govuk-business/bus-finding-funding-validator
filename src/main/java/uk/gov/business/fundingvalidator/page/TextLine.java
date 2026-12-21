package uk.gov.business.fundingvalidator.page;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;
import org.jspecify.annotations.Nullable;

/**
 * Text that a person would read as one line, though it can be split between tags: "Call <b>01632</b> 960123". What is
 * looked for in a page is looked for in these.
 */
public final class TextLine {

    /** Tags that do not break up a line. */
    public static final Set<String> WITHIN_LINE = Set.of(
            "a", "abbr", "b", "bdi", "bdo", "cite", "code", "data", "del", "dfn", "em", "font", "i", "ins", "kbd",
            "label", "mark", "q", "s", "small", "span", "strong", "sub", "sup", "time", "u", "wbr");

    private final List<TextNode> parts = new ArrayList<>();
    private String text = "";

    private TextLine() {}

    public String text() {
        return text;
    }

    public List<TextNode> parts() {
        return parts;
    }

    /** The nearest tag of this kind that the line is inside, if there is one. */
    @Nullable Element within(String tag) {
        return parts.getFirst().parent() instanceof Element parent ? parent.closest(tag) : null;
    }

    public static List<TextLine> of(Document page) {
        var lines = new ArrayList<TextLine>();
        page.traverse(new NodeVisitor() {
            private TextLine line = new TextLine();

            @Override
            public void head(Node node, int depth) {
                if (node instanceof TextNode part) {
                    line.parts.add(part);
                } else {
                    breakAt(node);
                }
            }

            @Override
            public void tail(Node node, int depth) {
                breakAt(node);
            }

            private void breakAt(Node node) {
                boolean breaks = node instanceof Element element && !WITHIN_LINE.contains(element.normalName());
                if (breaks && !line.parts.isEmpty()) {
                    line.join();
                    // The spaces between tags are not lines.
                    if (!line.text.isBlank()) {
                        lines.add(line);
                    }
                    line = new TextLine();
                }
            }
        });
        return lines;
    }

    private void join() {
        var whole = new StringBuilder();
        for (TextNode part : parts) {
            whole.append(part.getWholeText());
        }
        text = whole.toString();
    }

    /** Takes what was found out of the page. It is given in order. */
    void remove(List<Found> found) {
        if (found.isEmpty()) {
            return;
        }
        // Goes through the tags and what was found side by side, as a page can have a great many of both.
        int next = 0;
        int start = 0;
        for (TextNode part : parts) {
            int end = start + part.getWholeText().length();
            var after = new StringBuilder();
            int kept = start;
            while (next < found.size() && found.get(next).start() < end) {
                Found one = found.get(next);
                // What takes its place goes where it began. The rest of it is taken out of the tags after that.
                if (one.start() >= start) {
                    after.append(text, kept, one.start()).append(one.replacement());
                }
                kept = Math.min(one.end(), end);
                if (one.end() > end) {
                    break;
                }
                next++;
            }
            part.text(after.append(text, kept, end).toString());
            start = end;
        }
        join();
    }
}
