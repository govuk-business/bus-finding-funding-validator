package uk.gov.business.fundingvalidator.page;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jspecify.annotations.Nullable;

/**
 * What is kept of a page: its text, with the headings, lists, tables, labels and links that say what each part of the
 * text is, and any data the page marks up for machines. Scripts, styles and images are taken out, and so are email
 * addresses, telephone numbers and the names of people where the page shows that they are. See {@link PersonNames} for
 * why some names can be left.
 *
 * <p>It is for code to read. It came from an outside site, so it must never be shown to a person as a web page.
 *
 * @param markup the copy
 * @param text the words of the page alone
 */
public record PageCopy(String markup, String text) {

    // The tags that say what the text is. Any other tag is not trusted: its text is kept, in a plain tag.
    private static final Set<String> KEPT = Set.of(
            "html",
            "head",
            "title",
            "meta",
            "body",
            "header",
            "footer",
            "nav",
            "main",
            "article",
            "section",
            "aside",
            "div",
            "p",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "hgroup",
            "ul",
            "ol",
            "li",
            "dl",
            "dt",
            "dd",
            "table",
            "caption",
            "colgroup",
            "col",
            "thead",
            "tbody",
            "tfoot",
            "tr",
            "th",
            "td",
            "br",
            "hr",
            "pre",
            "blockquote",
            "address",
            "figure",
            "figcaption",
            "details",
            "summary",
            "form",
            "fieldset",
            "legend",
            "script");

    // Tags that are taken out with everything in them. So is a script, unless it is data.
    private static final Set<String> TAKEN_OUT = Set.of(
            "style",
            "link",
            "base",
            "img",
            "picture",
            "source",
            "svg",
            "math",
            "video",
            "audio",
            "track",
            "canvas",
            "iframe",
            "frame",
            "object",
            "embed",
            "applet",
            "template",
            "input",
            "select",
            "datalist",
            "textarea");

    // Scripts of these types are data, not instructions.
    private static final Set<String> DATA_TYPES = Set.of("application/ld+json", "application/json");

    // Everything else a tag can carry is taken out, such as styles, instructions to run and hidden values.
    private static final Set<String> KEPT_ATTRIBUTES = Set.of(
            "id",
            "class",
            "href",
            "lang",
            "datetime",
            "name",
            "property",
            "content",
            "itemscope",
            "itemtype",
            "itemprop",
            "scope",
            "colspan",
            "rowspan",
            "type",
            "rel");

    // Links to an email address that has been disguised, and to a person or a group on a messaging service.
    private static final Pattern CONTACT_LINK = Pattern.compile(
            "https?://(?:[^/]+\\.)?(?:wa\\.me|whatsapp\\.com|t\\.me)(?:[/?].*)?"
                    + "|https?://[^/]+/cdn-cgi/l/email-protection.*",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EMAIL_LINK = Pattern.compile(
            "\\s*mailto:\\s*[^?\\s].*|.*/cdn-cgi/l/email-protection.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TELEPHONE_LINK =
            Pattern.compile("\\s*(?:tel|sms|callto):.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // How a page marks what it says about a person, in the standard way and in the names many sites use.
    private static final Pattern ABOUT_PERSON = Pattern.compile("schema\\.org/Person\\b");
    private static final Pattern AUTHOR = Pattern.compile(
            "(?<![\\w-])(?:author|byline|author-name|contact-name|contact-person)(?![\\w-])", Pattern.CASE_INSENSITIVE);

    // A name, a job title and an organisation can each have a line before the contact detail.
    private static final int LINES_ABOVE_DETAIL = 3;
    private static final int LONGEST_LINE_BETWEEN = 80;

    private static final int LONGEST_LINK = PageAddress.LONGEST;

    /**
     * @param charset how the site says the page is written, or null to go by what the page says
     * @param address where the page came from, for working out its links
     * @param mostCharacters the longest copy to make
     * @throws PageTooLargeException if the copy would be longer. A small page can be written to give a very large one
     */
    static PageCopy of(byte[] body, @Nullable Charset charset, URI address, int mostCharacters) throws IOException {
        Document page = Jsoup.parse(
                new ByteArrayInputStream(body), charset == null ? null : charset.name(), address.toString());

        // Before the tag that links are worked out from is taken out.
        keepWebLinks(page, address, mostCharacters);
        for (Element element : page.getAllElements()) {
            takeOutUnwanted(element);
        }
        for (Element element : page.getAllElements()) {
            keepAttributes(element);
            String tag = element.normalName();
            if (element != page && !KEPT.contains(tag) && !TextLine.WITHIN_LINE.contains(tag)) {
                element.tagName("span");
            }
        }
        removeContactDetails(page);
        removeNames(page);

        page.outputSettings().prettyPrint(false);
        // The database cannot hold this character.
        String markup = page.outerHtml().replace("\0", "");
        if (markup.length() > mostCharacters) {
            throw new PageTooLargeException();
        }
        return new PageCopy(markup, page.text());
    }

    /** Whether a contact detail or a person's name was taken out of this text. */
    public static boolean hasRemoved(String text) {
        return text.contains(PersonNames.NAME_REMOVED) || PersonNames.hasDetailRemoved(text);
    }

    String fingerprint() {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("This version of Java cannot work out a SHA-256", e);
        }
    }

    // Links are kept in full, as the copy is read apart from the site. Any that is not a web address is taken out,
    // which covers those that start an email or a telephone call.
    private static void keepWebLinks(Document page, URI address, int mostCharacters) throws PageTooLargeException {
        // A page can say what its links are worked out from. A very long one would be added to every link.
        if (page.baseUri().length() > LONGEST_LINK) {
            page.setBaseUri(address.toString());
        }
        int characters = 0;
        for (Element element : page.select("[href]")) {
            String link = element.attr("href").length() > LONGEST_LINK ? "" : element.absUrl("href");
            if (isWebLink(link)) {
                element.attr("href", link);
                characters += link.length();
                if (characters > mostCharacters) {
                    throw new PageTooLargeException();
                }
            } else {
                sayWhatWasRemoved(element);
                element.removeAttr("href");
            }
        }
    }

    // "Jane Smith" can be a link that sends an email. What is left then says so, as it does for an address in the text.
    private static void sayWhatWasRemoved(Element link) {
        String address = link.attr("href");
        String removed;
        if (EMAIL_LINK.matcher(address).matches()) {
            removed = ContactDetails.EMAIL_REMOVED;
        } else if (TELEPHONE_LINK.matcher(address).matches()
                || (CONTACT_LINK.matcher(address).matches()
                        && !ContactDetails.find(address).isEmpty())) {
            removed = ContactDetails.TELEPHONE_REMOVED;
        } else {
            return;
        }
        // Only the text directly in the link. Looking at all that is inside it would be slow where links are nested.
        if (ContactDetails.find(link.ownText()).isEmpty()) {
            link.appendText(" " + removed);
        }
    }

    /** Whether a link goes to a web page, and not to a way of contacting someone. */
    public static boolean isWebLink(String link) {
        if (link.length() > LONGEST_LINK || !(link.startsWith("https://") || link.startsWith("http://"))) {
            return false;
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(link.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // Not written as a link should be, so there is no telling what is in it.
            return false;
        }
        return !CONTACT_LINK.matcher(link).matches()
                && ContactDetails.find(decoded).isEmpty();
    }

    // All of a tag's unwanted contents at once, as taking out a great many one by one is slow.
    private static void takeOutUnwanted(Element parent) {
        List<Node> wanted =
                parent.childNodes().stream().filter(PageCopy::isWanted).toList();
        if (wanted.size() < parent.childNodeSize()) {
            parent.empty();
            parent.appendChildren(wanted);
        }
    }

    private static boolean isWanted(Node node) {
        if (node instanceof Element element) {
            return element.normalName().equals("script") ? isData(element) : !TAKEN_OUT.contains(element.normalName());
        }
        // Some old tags hold their text as if it were a script.
        if (node instanceof DataNode) {
            return node.parent() instanceof Element parent
                    && parent.normalName().equals("script");
        }
        return node instanceof TextNode;
    }

    private static boolean isData(Element script) {
        String type = script.attr("type");
        int end = type.indexOf(';');
        return DATA_TYPES.contains(
                (end < 0 ? type : type.substring(0, end)).strip().toLowerCase(Locale.ROOT));
    }

    private static void keepAttributes(Element element) {
        for (Attribute attribute : element.attributes().asList()) {
            String name = attribute.getKey();
            if (!KEPT_ATTRIBUTES.contains(name.toLowerCase(Locale.ROOT))) {
                element.removeAttr(name);
            } else if (!name.equalsIgnoreCase("href") && !attribute.getValue().isEmpty()) {
                element.attr(name, ContactDetails.removeHidden(attribute.getValue()));
            }
        }
    }

    private static void removeContactDetails(Document page) {
        // Each piece of text by itself, and then each line, for a number or an address that is split between tags.
        for (Node node : page.nodeStream().toList()) {
            if (node instanceof TextNode text) {
                text.text(ContactDetails.remove(text.getWholeText()));
            } else if (node instanceof DataNode data) {
                data.setWholeData(ContactDetails.removeHidden(data.getWholeData()));
            }
        }
        for (TextLine line : TextLine.of(page)) {
            line.remove(ContactDetails.find(line.text()));
        }
    }

    // After the contact details, as what is left in their place helps to show what is a name.
    private static void removeNames(Document page) {
        for (Element script : page.select("script")) {
            PageData.withoutNames(script.data())
                    .ifPresentOrElse(data -> script.empty().appendChild(new DataNode(data)), script::remove);
        }
        for (Element meta : page.select("meta[content]")) {
            String of = (meta.attr("name") + meta.attr("property")).toLowerCase(Locale.ROOT);
            String content = meta.attr("content");
            meta.attr(
                    "content",
                    of.endsWith("author") || of.endsWith("creator")
                            ? Found.remove(content, PersonNames.findAll(content))
                            : PersonNames.remove(content));
        }

        Set<Node> aboutPeople = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Element element : page.getAllElements()) {
            // A tag comes before the tags inside it.
            if (ABOUT_PERSON.matcher(element.attr("itemtype")).find()
                    || AUTHOR.matcher(element.attr("itemprop") + " " + element.attr("rel") + " " + element.className())
                            .find()
                    || (element.parent() != null && aboutPeople.contains(element.parent()))) {
                aboutPeople.add(element);
            }
        }

        List<TextLine> lines = TextLine.of(page);
        for (int i = 0; i < lines.size(); i++) {
            TextLine line = lines.get(i);
            boolean aboutPerson = line.parts().stream().anyMatch(part -> aboutPeople.contains(part.parent()));
            line.remove(aboutPerson ? PersonNames.findAll(line.text()) : PersonNames.find(line.text()));
            // A name on a line of its own, after a label or in the lines above a contact detail.
            if (i > 0 && PersonNames.isNameLabel(lines.get(i - 1).text())) {
                line.remove(PersonNames.atStartOf(line.text(), 1));
            } else {
                List<Found> name = PersonNames.atStartOf(line.text(), 2);
                if (!name.isEmpty()
                        && ((i > 0 && PersonNames.isLabel(lines.get(i - 1).text())) || isAboveDetail(lines, i))) {
                    line.remove(name);
                }
            }
        }
    }

    private static boolean isAboveDetail(List<TextLine> lines, int i) {
        Element row = lines.get(i).within("tr");
        for (int next = i + 1; next < lines.size() && next <= i + LINES_ABOVE_DETAIL; next++) {
            TextLine line = lines.get(next);
            // Another row of a table, or another item in a list of them, is about something else.
            if (line.within("tr") != row || line.within("dt") != null) {
                return false;
            }
            String text = line.text();
            if (PersonNames.hasDetailRemoved(text)) {
                return true;
            }
            // A paragraph in between means they are not about the same thing.
            if (text.length() > LONGEST_LINE_BETWEEN) {
                return false;
            }
        }
        return false;
    }
}
