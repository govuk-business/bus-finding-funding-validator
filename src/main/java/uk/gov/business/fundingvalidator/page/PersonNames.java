package uk.gov.business.fundingvalidator.page;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the names of people in text, where the text shows that a name is a person's: after a label such as "Key
 * contact", after a title such as "Dr", or beside an email address or a telephone number that has been removed.
 *
 * <p>It cannot find every name. One in an ordinary sentence looks the same as the name of a scheme or a place, and is
 * left. It does not go by a list of first names: that would find some people's names and not others', depending on
 * where the names come from.
 */
final class PersonNames {

    static final String NAME_REMOVED = "[name removed]";

    // One or more words that each start with a capital letter, with the small words some names have in them. The first
    // can come straight after a small letter, as a label and a name can be in tags with no space between them.
    private static final String CAPITALISED = "\\p{Lu}[\\p{L}'’]{0,30}+(?:-\\p{Lu}[\\p{L}'’]{0,30}+){0,3}\\.?";
    private static final Pattern PHRASE = Pattern.compile("(?<![\\p{Lu}\\p{N}'’-])" + CAPITALISED
            + "(?:[\\s\\u00a0]{1,3}"
            + "(?:(?:van|von|der|den|de|la|le|da|di|dos|bin|binte|ibn|al|el|ap|y)[\\s\\u00a0-]){0,2}" + CAPITALISED
            + "){0,7}");
    private static final Pattern WORD = Pattern.compile("[^\\s\\u00a0]+");

    private static final Set<String> TITLES = Set.of(
            "mr",
            "mrs",
            "ms",
            "miss",
            "mx",
            "dr",
            "prof",
            "professor",
            "sir",
            "dame",
            "lord",
            "lady",
            "cllr",
            "councillor",
            "rev",
            "reverend");

    // A phrase with one of these in it is the name of an organisation, a scheme or a place, even if it starts with a
    // person's name.
    private static final Set<String> ORGANISATIONS = words("""
            academy agency alliance association authority award awards bank borough bursary business businesses capital
            centre challenge chamber charity city club college commission community company competition consortium
            corporation council county department district enterprise enterprises equity federation fellowship finance
            foundation fund funding funds gateway government grant grants group growth hall holdings house hub industries
            industry initiative innovation institute institution invest investment investments kingdom limited loan loans
            ltd ministry museum network office park partners partnership plc prize programme project region road scheme
            schemes school service services society square street trust union university valley ventures""");

    // Words that start with a capital in headings, labels and job titles, and are not part of a name.
    private static final Set<String> NOT_NAMES = words("""
            a about accountant additional address administrator adviser advisor advisory after all also amount an and any
            application applications apply applying are area areas as ask assistant associate at author available
            back be before benefits book by call can case chair chat check chief click closed closes closing coming
            complete contact contacts coordinator co-ordinator criteria customer date dates deadline deputy
            details development digital director do documents does download east eligibility eligible email e-mail
            employees england english enquire enquiries enquiry european events executive exporting faq faqs find follow
            for form forms founder free from full further general get give go great green guidance guide have head
            help helpdesk helpline here home hours how i if important in information innovate ireland is it its job jobs
            join key latest launch lead leader learn legal level line links local location london looking main make
            manager managing marketing may media meet members message mobile monday more my name national need net new
            news next no north northern not notes now of officer on online only open opening opens operations opportunity
            or other our out overview page partner people person phone planning please policy post president press
            previous privacy process procurement public publication published questions read receive regional register
            related relationship request research resources rural sales scotland scottish search secretary sector see
            send senior share sign skills small south southern speak specialist staff start starting states status steps
            strategic subscribe success summary support supported sustainability talk team technical technology tel
            telephone terms text that the their there these they this to today together tools top touch training type
            uk united up update updates upcoming us use useful value vice view visit wales want we webinar website
            welcome welsh west what when where who why will with work working you your zero
            tuesday wednesday thursday friday saturday sunday january february march april june july august september
            october november december""");

    private static final Set<String> JOBS = Set.of(
            "manager",
            "director",
            "officer",
            "adviser",
            "advisor",
            "lead",
            "leader",
            "head",
            "coordinator",
            "co-ordinator",
            "executive",
            "assistant",
            "administrator",
            "specialist",
            "founder",
            "chair");

    private static final int LONGEST_CONTEXT = 120;

    // Something that can only be followed by a name, so that one word is enough.
    private static final String NAME_LABEL =
            "(?:(?:key|main|lead|named|primary|your|first)\\s+contact(?:\\s+(?:name|person))?|contact\\s+(?:name|person)"
                    + "|name\\s+of\\s+contact)";
    // Something that is often followed by a name.
    private static final String LABEL = "(?:contacts?(?:\\s+(?:us|details|information))?|author|written\\s+by"
            + "|posted\\s+by|case\\s+officer|(?:[\\p{L}]+\\s+)?(?:manager|adviser|advisor|director|lead))";
    private static final String GAP = "[\\s\\u00a0]{0,3}[:\\u2013\\u2014-]?[\\s\\u00a0]{0,3}";

    private static final Pattern AFTER_NAME_LABEL = ignoringCase("(?<![\\p{L}])" + NAME_LABEL + GAP + "$");
    private static final Pattern AFTER_LABEL =
            ignoringCase("(?<![\\p{L}])" + LABEL + "[\\s\\u00a0]{0,3}:[\\s\\u00a0]{0,3}$");
    private static final Pattern ONLY_NAME_LABEL = ignoringCase("\\s*" + NAME_LABEL + GAP);
    private static final Pattern ONLY_LABEL = ignoringCase("\\s*" + LABEL + GAP);

    private static final String DETAIL_REMOVED = "(?:" + Pattern.quote(ContactDetails.EMAIL_REMOVED) + "|"
            + Pattern.quote(ContactDetails.TELEPHONE_REMOVED) + ")";
    private static final Pattern HAS_DETAIL = Pattern.compile(DETAIL_REMOVED);
    private static final Pattern AFTER_DETAIL = ignoringCase(DETAIL_REMOVED + "[\\s\\u00a0,;:(\\u2013\\u2014-]{1,4}$");
    // "Jane Smith, Grants Manager, on [email address removed]"
    private static final String JOINING = "[\\s\\u00a0,;:()/|\\u2013\\u2014-]{0,4}";
    private static final Pattern BEFORE_DETAIL = ignoringCase("^" + JOINING
            + "(?:(?:[\\p{L}&-]{1,20}[\\s\\u00a0]){0,4}"
            + "(?:" + String.join("|", JOBS) + ")(?:[\\s\\u00a0](?:of|for)(?:[\\s\\u00a0][\\p{L}&-]{1,20}){1,3})?"
            + JOINING + ")?"
            + "(?:(?:on|at|via|by|or|and|is|email|e-mail|tel|telephone|phone|mobile|call|t|e|m)\\.?" + JOINING
            + "){0,4}"
            + DETAIL_REMOVED);
    private static final Pattern AND_ANOTHER =
            ignoringCase("^[\\s\\u00a0]{0,3}(?:,|/|&|and|or|,[\\s\\u00a0]and)[\\s\\u00a0]{0,3}$");

    private static final int LONGEST_NAME_LINE = 80;

    private PersonNames() {}

    /** The names in a text that it shows to be people's. */
    static List<Found> find(String text) {
        List<Phrase> phrases = phrases(text);
        var people = new boolean[phrases.size()];
        for (int i = 0; i < people.length; i++) {
            people[i] = isPerson(text, phrases.get(i));
        }
        // "Jane Smith and Tom Brown": what shows that one is a person shows that the other is.
        for (int i = 1; i < people.length; i++) {
            people[i] |= people[i - 1] && isAnother(text, phrases.get(i - 1), phrases.get(i));
        }
        for (int i = people.length - 2; i >= 0; i--) {
            people[i] |= people[i + 1] && isAnother(text, phrases.get(i), phrases.get(i + 1));
        }

        var found = new ArrayList<Found>();
        for (int i = 0; i < people.length; i++) {
            if (people[i]) {
                found.add(phrases.get(i).found());
            }
        }
        return found;
    }

    /** Everything in a text that could be a person's name, for text that is known to be about a person. */
    static List<Found> findAll(String text) {
        return phrases(text).stream()
                .filter(phrase -> phrase.words() > 1 || phrase.titled())
                .map(Phrase::found)
                .toList();
    }

    static String remove(String text) {
        return Found.remove(text, find(text));
    }

    /** Whether a line is nothing but a label that a name comes after. */
    static boolean isLabel(String line) {
        return line.length() <= LONGEST_NAME_LINE && ONLY_LABEL.matcher(line).matches();
    }

    /** Whether a line is nothing but a label that only a name comes after. */
    static boolean isNameLabel(String line) {
        return line.length() <= LONGEST_NAME_LINE
                && ONLY_NAME_LABEL.matcher(line).matches();
    }

    static boolean hasDetailRemoved(String line) {
        return HAS_DETAIL.matcher(line).find();
    }

    /** The name a short line starts with, or nothing. A line of another kind that starts with one is not counted. */
    static List<Found> atStartOf(String line, int fewestWords) {
        if (line.length() > LONGEST_NAME_LINE) {
            return List.of();
        }
        return phrases(line).stream()
                .limit(1)
                .filter(phrase -> phrase.words() >= fewestWords || phrase.titled())
                .filter(phrase -> line.substring(0, phrase.start()).isBlank())
                // All of the line, or up to a comma, a bracket or a dash.
                .filter(phrase -> line.substring(phrase.end()).matches("(?s)[\\s\\u00a0]*+(?:[,(|\\u2013\\u2014-].*)?"))
                .map(Phrase::found)
                .toList();
    }

    private static boolean isPerson(String text, Phrase phrase) {
        String before = text.substring(Math.max(0, phrase.start() - LONGEST_CONTEXT), phrase.start());
        if (phrase.titled() || AFTER_NAME_LABEL.matcher(before).find()) {
            return true;
        }
        if (phrase.words() < 2) {
            return false;
        }
        String after = text.substring(phrase.end(), Math.min(text.length(), phrase.end() + 2 * LONGEST_CONTEXT));
        return AFTER_LABEL.matcher(before).find()
                || AFTER_DETAIL.matcher(before).find()
                || BEFORE_DETAIL.matcher(after).find();
    }

    private static boolean isAnother(String text, Phrase first, Phrase second) {
        return second.start() - first.end() <= 10
                && second.words() > 1
                && first.words() > 1
                && AND_ANOTHER
                        .matcher(text.substring(first.end(), second.start()))
                        .matches();
    }

    /** The part of a run of capitalised words that could be a person's name. */
    private record Phrase(int start, int end, int words, boolean titled) {
        Found found() {
            return new Found(start, end, NAME_REMOVED);
        }
    }

    private static List<Phrase> phrases(String text) {
        var phrases = new ArrayList<Phrase>();
        Matcher phrase = PHRASE.matcher(text);
        while (phrase.find()) {
            addNames(phrases, phrase.group(), phrase.start());
        }
        return phrases;
    }

    // A run of capitalised words can go past the end of a sentence, so each sentence in it is looked at by itself.
    private static void addNames(List<Phrase> phrases, String run, int offset) {
        var words = new ArrayList<Word>();
        Matcher matcher = WORD.matcher(run);
        while (matcher.find()) {
            var word = new Word(matcher.group(), offset + matcher.start());
            words.add(word);
            if (word.endsSentence()) {
                addName(phrases, words);
                words.clear();
            }
        }
        addName(phrases, words);
    }

    private static void addName(List<Phrase> phrases, List<Word> words) {
        int first = 0;
        while (first < words.size()
                && !words.get(first).isTitle()
                && words.get(first).isNotName()) {
            // Before the name, such as "Contact" or "Email", so it is passed over. An organisation is not.
            if (words.get(first).isOrganisation()) {
                return;
            }
            first++;
        }
        int start = first;
        while (first < words.size() && words.get(first).isTitle()) {
            first++;
        }
        boolean titled = first > start;
        int next = first;
        while (next < words.size() && !words.get(next).isNotName()) {
            next++;
        }
        if (next == first) {
            // There can be a name after this: "Dr Who Contact Jane Smith".
            if (titled) {
                addName(phrases, words.subList(first, words.size()));
            }
            return;
        }
        // "Jane Smith Grants Manager" is a person and their job. "Jane Smith Foundation" is an organisation.
        for (int i = next; i < words.size(); i++) {
            if (words.get(i).isOrganisation()) {
                boolean job = words.subList(i + 1, Math.min(words.size(), i + 3)).stream()
                        .anyMatch(Word::isJob);
                if (!job) {
                    return;
                }
                break;
            }
        }
        Word last = words.get(next - 1);
        phrases.add(new Phrase(words.get(start).start(), last.end(), next - first, titled));
    }

    private record Word(String text, int start) {

        // The full stop after an initial is part of the name, and the one that ends a sentence is not.
        int end() {
            return start + text.length() - (endsSentence() ? 1 : 0);
        }

        boolean endsSentence() {
            return text.endsWith(".") && text.length() > 2 && !isTitle();
        }

        boolean isTitle() {
            return TITLES.contains(plain(text));
        }

        boolean isOrganisation() {
            return ORGANISATIONS.contains(plain(text));
        }

        boolean isJob() {
            return JOBS.contains(plain(text));
        }

        boolean isNotName() {
            return isOrganisation() || NOT_NAMES.contains(plain(text)) || isAbbreviation(text);
        }
    }

    private static String plain(String word) {
        return word.replaceAll("(?:['’]s)?\\.?$", "").toLowerCase(Locale.ROOT);
    }

    // Such as "SME" or "NHS". One letter is an initial, and longer words can be a name written in capitals.
    private static boolean isAbbreviation(String word) {
        String letters = word.replace(".", "");
        return (letters.length() == 2 || letters.length() == 3) && letters.equals(letters.toUpperCase(Locale.ROOT));
    }

    private static Pattern ignoringCase(String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static Set<String> words(String list) {
        return Set.copyOf(Arrays.asList(list.strip().split("\\s+")));
    }
}
