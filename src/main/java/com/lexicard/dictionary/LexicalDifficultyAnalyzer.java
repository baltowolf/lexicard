package com.lexicard.dictionary;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LexicalDifficultyAnalyzer {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z]+(?:[-'][A-Za-z]+)*");
    private static final Set<String> FUNCTION_WORDS = Set.of(
            "a", "an", "the", "this", "that", "these", "those", "there", "here",
            "i", "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them",
            "my", "your", "his", "its", "our", "their", "mine", "yours", "hers", "ours", "theirs",
            "who", "what", "which", "where", "when", "why", "how", "whose", "whom",
            "and", "or", "but", "if", "while", "because", "as", "so", "than", "though", "although",
            "be", "am", "is", "are", "was", "were", "been", "being", "do", "does", "did", "done",
            "have", "has", "had", "having", "will", "would", "shall", "should", "can", "could",
            "may", "might", "must", "ought", "not", "no", "yes", "just", "really", "very", "too",
            "someone", "somebody", "something", "anyone", "anybody", "anything", "everyone", "everybody",
            "everything", "one", "ones", "all", "any", "some", "many", "much", "more", "most", "such", "know"
    );
    private static final Set<String> PHRASE_BOUNDARY_STOP = Set.of(
            "a", "an", "the", "this", "that", "these", "those", "i", "you", "he", "she", "it", "we", "they",
            "me", "him", "her", "us", "them", "my", "your", "his", "its", "our", "their",
            "and", "or", "but", "if", "while", "because", "as", "so", "than", "though", "although",
            "be", "am", "is", "are", "was", "were", "been", "being", "do", "does", "did", "done",
            "have", "has", "had", "having", "will", "would", "shall", "should", "can", "could",
            "may", "might", "must", "not", "no", "in", "on", "at", "by", "from", "with", "about",
            "of", "for", "to", "into", "onto", "upon"
    );
    private static final Set<String> PARTICLES = Set.of(
            "up", "down", "out", "off", "on", "in", "over", "away", "back", "through", "around", "about",
            "into", "for", "with", "to", "after", "across", "along", "apart", "ahead", "aside", "by",
            "forward", "together", "under", "against", "upon"
    );
    private static final Set<String> PREPOSITIONAL_IDIOM_START = Set.of(
            "in", "at", "by", "on", "for", "to", "with", "without", "under", "over", "out"
    );
    private static final Set<String> LIKELY_VERBS = Set.of(
            "add", "allow", "back", "break", "bring", "build", "burn", "call", "carry", "catch", "check",
            "come", "contribute", "cut", "deal", "deny", "die", "draw", "dress", "drive", "drop", "expose",
            "fall", "figure", "fill", "find", "focus", "get", "give", "go", "grow", "hand", "hang", "hold",
            "keep", "kick", "knock", "leave", "let", "lie", "look", "make", "move", "pass", "pay", "pick",
            "play", "plot", "point", "pull", "push", "put", "rely", "replace", "result", "run", "send",
            "set", "settle", "show", "shut", "sit", "slip", "slump", "slow", "sort", "speak", "stand",
            "stick", "submit", "swear", "take", "talk", "tear", "tell", "think", "throw", "try", "turn",
            "use", "wait", "wake", "walk", "wear", "withdraw", "work", "write"
    );

    private final WordNormalizer normalizer;
    private final DictionaryClient dictionaryClient;
    private final Map<String, Pattern> phrasePatterns = new ConcurrentHashMap<>();

    public LexicalDifficultyAnalyzer(WordNormalizer normalizer, DictionaryClient dictionaryClient) {
        this.normalizer = normalizer;
        this.dictionaryClient = dictionaryClient;
    }

    public Optional<String> findHardestExpression(
            String sourceText,
            String originalHeadword,
            Collection<String> knownHeadwords
    ) {
        return findHardestExpressionCandidates(sourceText, originalHeadword, knownHeadwords)
                .stream()
                .findFirst();
    }

    public List<String> findHardestExpressionCandidates(
            String sourceText,
            String originalHeadword,
            Collection<String> knownHeadwords
    ) {
        List<Candidate> candidates = buildCandidates(sourceText, originalHeadword, knownHeadwords);
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Candidate> selectedForFrequency = selectForFrequencyLookup(candidates);
        Map<String, Double> frequencies = dictionaryClient.fetchFrequencies(
                selectedForFrequency.stream().map(c -> c.text).toList());
        return rankCandidates(selectedForFrequency, frequencies);
    }

    /**
     * Same candidate rules, but without network frequency lookups. Used when a legacy
     * sentence card must be converted to a normal example immediately.
     */
    public List<String> findHardestLocalCandidates(
            String sourceText,
            String originalHeadword,
            Collection<String> knownHeadwords
    ) {
        List<Candidate> candidates = buildCandidates(sourceText, originalHeadword, knownHeadwords);
        if (candidates.isEmpty()) {
            return List.of();
        }
        return rankCandidates(selectForFrequencyLookup(candidates), Map.of());
    }

    private List<Candidate> buildCandidates(
            String sourceText,
            String originalHeadword,
            Collection<String> knownHeadwords
    ) {
        List<String> tokens = tokenize(sourceText);
        if (tokens.size() < 2) {
            return List.of();
        }

        String original = normalizer.toBaseForm(originalHeadword);
        String[] originalParts = original.split(" ");
        if (originalParts.length >= 2 && originalParts.length <= 3
                && PARTICLES.contains(originalParts[originalParts.length - 1])
                && LIKELY_VERBS.contains(normalizer.lemmatizeSingle(originalParts[0]))) {
            return List.of();
        }
        boolean phraseHeadword = originalParts.length > 1 && originalParts.length <= 6
                && !FUNCTION_WORDS.contains(originalParts[0]);
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        addSingleWordCandidates(tokens, candidates);
        addPhraseCandidates(tokens, sourceText.toLowerCase(Locale.ROOT), candidates);
        addKnownExpressionCandidates(sourceText, knownHeadwords, candidates);
        candidates.values().removeIf(c -> {
            String candidate = normalizer.toBaseForm(c.text);
            if (candidate.equals(original)) {
                return true;
            }
            return phraseHeadword && c.text.contains(" ") && containsPhrase(original, c.text);
        });
        return new ArrayList<>(candidates.values());
    }

    private List<String> rankCandidates(List<Candidate> selected, Map<String, Double> frequencies) {
        return selected.stream()
                .filter(c -> c.type != CandidateType.WORD
                        || isUsableWordFrequency(frequencies.get(c.text)))
                .map(c -> c.withScore(difficultyScore(c, frequencies.get(c.text))))
                .filter(c -> c.score > 0)
                .sorted(Comparator.comparingDouble((Candidate c) -> c.score)
                        .thenComparingInt(c -> c.type.priority)
                        .thenComparingInt(c -> c.text.split(" ").length)
                        .reversed())
                .map(c -> c.text)
                .distinct()
                .limit(12)
                .toList();
    }

    private void addSingleWordCandidates(List<String> tokens, Map<String, Candidate> candidates) {
        for (String token : tokens) {
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.length() < 3 || lower.contains("'") || FUNCTION_WORDS.contains(lower)) {
                continue;
            }
            String lemma = normalizer.lemmatizeSingle(lower);
            if (lemma.length() < 3 || FUNCTION_WORDS.contains(lemma)) {
                continue;
            }
            candidates.putIfAbsent(lemma, new Candidate(lemma, CandidateType.WORD, 0));
            // Keep the surface form too: dictionaries may know "unfazed" while the
            // mechanically derived lemma "unfaze" is unusable as a card.
            if (!lower.equals(lemma) && !FUNCTION_WORDS.contains(lower)) {
                candidates.putIfAbsent(lower, new Candidate(lower, CandidateType.WORD, 0));
            }
        }
    }

    private void addPhraseCandidates(List<String> tokens, String sourceText, Map<String, Candidate> candidates) {
        for (int start = 0; start < tokens.size(); start++) {
            for (int length = 2; length <= 5 && start + length <= tokens.size(); length++) {
                List<String> parts = tokens.subList(start, start + length);
                String first = parts.get(0).toLowerCase(Locale.ROOT);
                String last = parts.get(parts.size() - 1).toLowerCase(Locale.ROOT);
                if (parts.stream().anyMatch(part -> part.contains("'"))) {
                    continue;
                }

                String raw = String.join(" ", parts).toLowerCase(Locale.ROOT);
                if (!containsPhrase(sourceText, raw)) {
                    continue;
                }
                boolean particleChain = parts.subList(1, parts.size()).stream()
                        .allMatch(part -> PARTICLES.contains(part.toLowerCase(Locale.ROOT)));
                if (length <= 3 && particleChain) {
                    String lemma = normalizer.lemmatizeSingle(first);
                    if (LIKELY_VERBS.contains(lemma)) {
                        String phrasal = (lemma + raw.substring(first.length())).replaceAll("\\s+", " ");
                        candidates.merge(phrasal, new Candidate(phrasal, CandidateType.PHRASAL, 0), Candidate::stronger);
                    }
                }

                // Generated collocations stay two words. Longer spans tend to be
                // clause fragments ("parents feel reluctant"), not lexical units.
                boolean regularExpression = length == 2
                        && !PHRASE_BOUNDARY_STOP.contains(first) && !PHRASE_BOUNDARY_STOP.contains(last)
                        && !FUNCTION_WORDS.contains(first) && !FUNCTION_WORDS.contains(last);
                boolean prepositionalIdiom = length == 2
                        && PREPOSITIONAL_IDIOM_START.contains(first)
                        && !PHRASE_BOUNDARY_STOP.contains(last) && !FUNCTION_WORDS.contains(last);
                if (regularExpression || prepositionalIdiom) {
                    candidates.merge(raw, new Candidate(raw, CandidateType.EXPRESSION, 0), Candidate::stronger);
                }
            }
        }
    }

    private void addKnownExpressionCandidates(
            String sourceText,
            Collection<String> knownHeadwords,
            Map<String, Candidate> candidates
    ) {
        if (knownHeadwords == null) {
            return;
        }
        String source = sourceText.toLowerCase(Locale.ROOT).replace('’', '\'');
        List<String> sourceTokens = tokenize(sourceText);
        for (String known : knownHeadwords) {
            if (known == null) {
                continue;
            }
            String cleaned = normalizer.clean(known);
            if (cleaned.length() < 3 || cleaned.length() > 80 || !cleaned.contains(" ")) {
                continue;
            }
            if (containsPhrase(source, cleaned) || matchesInflectedKnownPhrase(sourceTokens, cleaned)) {
                String candidate = normalizer.toBaseForm(cleaned);
                candidates.merge(candidate, new Candidate(candidate, CandidateType.KNOWN_EXPRESSION, 0), Candidate::stronger);
            }
        }
    }

    private boolean matchesInflectedKnownPhrase(List<String> sourceTokens, String known) {
        String[] parts = known.split(" ");
        if (parts.length < 2 || parts.length > 5) {
            return false;
        }
        String firstBase = normalizer.lemmatizeSingle(parts[0]);
        for (int start = 0; start + parts.length <= sourceTokens.size(); start++) {
            String actualFirst = sourceTokens.get(start).toLowerCase(Locale.ROOT);
            if (!normalizer.lemmatizeSingle(actualFirst).equals(firstBase)) {
                continue;
            }
            boolean matches = true;
            for (int i = 1; i < parts.length; i++) {
                if (!sourceTokens.get(start + i).equalsIgnoreCase(parts[i])) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return true;
            }
        }
        return false;
    }

    private boolean containsPhrase(String text, String phrase) {
        Pattern pattern = phrasePatterns.computeIfAbsent(phrase,
                key -> Pattern.compile("(?<![a-z])" + Pattern.quote(key) + "(?![a-z])"));
        return pattern.matcher(text).find();
    }

    private static List<Candidate> selectForFrequencyLookup(Collection<Candidate> values) {
        List<Candidate> result = new ArrayList<>();
        addTop(result, values, CandidateType.KNOWN_EXPRESSION, 5);
        addTop(result, values, CandidateType.PHRASAL, 4);
        addTop(result, values, CandidateType.EXPRESSION, 8, 2);
        addTop(result, values, CandidateType.EXPRESSION, 5, 3);
        addTop(result, values, CandidateType.WORD, 30);
        return result;
    }

    private static void addTop(
            List<Candidate> output,
            Collection<Candidate> values,
            CandidateType type,
            int limit
    ) {
        addTop(output, values, type, limit, 0);
    }

    private static void addTop(
            List<Candidate> output,
            Collection<Candidate> values,
            CandidateType type,
            int limit,
            int minimumWordCount
    ) {
        Set<String> alreadyAdded = new HashSet<>();
        output.forEach(c -> alreadyAdded.add(c.text));
        values.stream()
                .filter(c -> c.type == type && !alreadyAdded.contains(c.text))
                .filter(c -> c.text.split(" ").length >= minimumWordCount)
                .sorted(Comparator.comparingInt((Candidate c) -> c.text.length()).reversed())
                .limit(limit)
                .forEach(output::add);
    }

    private static boolean isUsableWordFrequency(Double frequency) {
        // Zero means the lemma is not a real corpus word; a very high frequency
        // means the word is too common to be the "hardest" item in a sentence.
        return frequency == null || (frequency > 0.0 && frequency <= 200.0);
    }

    private static double difficultyScore(Candidate candidate, Double frequency) {
        double score;
        if (frequency == null) {
            score = candidate.type == CandidateType.WORD
                    ? 20 + Math.min(candidate.text.length(), 15)
                    : 15 + Math.min(candidate.text.length(), 30) * 0.4;
        } else {
            double rarity = -14 * Math.log10(frequency + 1);
            if (candidate.type == CandidateType.WORD) {
                score = 70 + rarity + Math.min(candidate.text.length(), 15) * 0.65;
            } else {
                score = 62 + rarity + Math.min(candidate.text.length(), 30) * 0.25 + 6;
            }
        }
        if (candidate.type == CandidateType.PHRASAL) {
            score += 4;
        } else if (candidate.type == CandidateType.KNOWN_EXPRESSION) {
            score += 25;
        }
        return score;
    }

    private static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text.replace('’', '\''));
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    private enum CandidateType {
        WORD(0), EXPRESSION(1), PHRASAL(2), KNOWN_EXPRESSION(3);
        private final int priority;
        CandidateType(int priority) { this.priority = priority; }
    }

    private static final class Candidate {
        private final String text;
        private final CandidateType type;
        private final double score;

        private Candidate(String text, CandidateType type, double score) {
            this.text = text;
            this.type = type;
            this.score = score;
        }

        private Candidate withScore(double newScore) {
            return new Candidate(text, type, newScore);
        }

        private static Candidate stronger(Candidate first, Candidate second) {
            return second.type.priority > first.type.priority ? second : first;
        }
    }
}
