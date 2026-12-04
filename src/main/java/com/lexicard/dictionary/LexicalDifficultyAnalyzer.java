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
            "everything", "one", "ones", "all", "any", "some", "many", "much", "more", "most", "such"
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
    private static final Set<String> BAD_PHRASAL_START = Set.of(
            "be", "have", "do", "say", "tell", "know", "think", "want", "need", "seem", "use"
    );

    private final WordNormalizer normalizer;
    private final DictionaryClient dictionaryClient;

    public LexicalDifficultyAnalyzer(WordNormalizer normalizer, DictionaryClient dictionaryClient) {
        this.normalizer = normalizer;
        this.dictionaryClient = dictionaryClient;
    }

    public Optional<String> findHardestExpression(
            String sourceText,
            String originalHeadword,
            Collection<String> knownHeadwords
    ) {
        List<String> tokens = tokenize(sourceText);
        if (tokens.size() < 2) {
            return Optional.empty();
        }

        String original = normalizer.clean(originalHeadword);
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        addSingleWordCandidates(tokens, candidates);
        addPhraseCandidates(tokens, sourceText.toLowerCase(Locale.ROOT), candidates);
        addKnownExpressionCandidates(sourceText, knownHeadwords, candidates);
        candidates.values().removeIf(c -> normalizer.clean(c.text).equals(original));
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        List<Candidate> selectedForFrequency = selectForFrequencyLookup(candidates.values());
        Map<String, Double> frequencies = dictionaryClient.fetchFrequencies(
                selectedForFrequency.stream().map(c -> c.text).toList());

        return selectedForFrequency.stream()
                .map(c -> c.withScore(difficultyScore(c, frequencies.get(c.text))))
                .filter(c -> c.score > 0)
                .max(Comparator.comparingDouble((Candidate c) -> c.score)
                        .thenComparingInt(c -> c.type.priority)
                        .thenComparingInt(c -> c.text.split(" ").length))
                .map(c -> c.text);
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
        }
    }

    private void addPhraseCandidates(List<String> tokens, String sourceText, Map<String, Candidate> candidates) {
        for (int start = 0; start < tokens.size(); start++) {
            for (int length = 2; length <= 5 && start + length <= tokens.size(); length++) {
                List<String> parts = tokens.subList(start, start + length);
                String first = parts.get(0).toLowerCase(Locale.ROOT);
                String last = parts.get(parts.size() - 1).toLowerCase(Locale.ROOT);
                if (first.contains("'") || last.contains("'")) {
                    continue;
                }

                String raw = String.join(" ", parts).toLowerCase(Locale.ROOT);
                if (!containsPhrase(sourceText, raw)) {
                    continue;
                }
                if (length <= 4 && PARTICLES.contains(last)) {
                    String lemma = normalizer.lemmatizeSingle(first);
                    if (!BAD_PHRASAL_START.contains(lemma) && !FUNCTION_WORDS.contains(lemma)) {
                        String phrasal = (lemma + raw.substring(first.length())).replaceAll("\\s+", " ");
                        candidates.merge(phrasal, new Candidate(phrasal, CandidateType.PHRASAL, 0), Candidate::stronger);
                    }
                }

                if (length <= 4 && !PHRASE_BOUNDARY_STOP.contains(first) && !PHRASE_BOUNDARY_STOP.contains(last)) {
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
        for (String known : knownHeadwords) {
            if (known == null) {
                continue;
            }
            String cleaned = normalizer.clean(known);
            if (cleaned.length() < 3 || cleaned.length() > 80 || !cleaned.contains(" ")) {
                continue;
            }
            if (containsPhrase(source, cleaned)) {
                candidates.merge(cleaned, new Candidate(cleaned, CandidateType.KNOWN_EXPRESSION, 0), Candidate::stronger);
            }
        }
    }

    private static boolean containsPhrase(String text, String phrase) {
        Pattern pattern = Pattern.compile("(?<![a-z])" + Pattern.quote(phrase) + "(?![a-z])");
        return pattern.matcher(text).find();
    }

    private static List<Candidate> selectForFrequencyLookup(Collection<Candidate> values) {
        List<Candidate> result = new ArrayList<>();
        addTop(result, values, CandidateType.KNOWN_EXPRESSION, 5);
        addTop(result, values, CandidateType.PHRASAL, 4);
        addTop(result, values, CandidateType.EXPRESSION, 8, 2);
        addTop(result, values, CandidateType.EXPRESSION, 5, 3);
        addTop(result, values, CandidateType.WORD, 10);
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
