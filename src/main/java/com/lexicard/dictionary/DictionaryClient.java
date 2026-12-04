package com.lexicard.dictionary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lexicard.dictionary.DictionaryModels.*;
import com.lexicard.dto.LexicardDtos.IdiomDto;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Component
public class DictionaryClient {

    private static final Logger log = LoggerFactory.getLogger(DictionaryClient.class);

    private static final Set<String> DERIVATION_PREFIXES = Set.of(
            "un", "in", "im", "il", "ir", "dis", "non", "re", "mis", "over", "under", "sub", "pre"
    );
    private static final List<String> SOURCE_PRIORITY =
            List.of("Cambridge", "Oxford", "FreeDict", "Wiktionary");

    private final CambridgeOxfordParser htmlParser;
    private final WordNormalizer normalizer;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final int timeoutMs;
    private final String userAgent;
    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private final Map<String, Optional<Double>> frequencyCache = new ConcurrentHashMap<>();

    public DictionaryClient(
            CambridgeOxfordParser htmlParser,
            WordNormalizer normalizer,
            ObjectMapper objectMapper,
            @Value("${dictionary.timeout-ms:6500}") int timeoutMs,
            @Value("${dictionary.user-agent:Mozilla/5.0}") String userAgent
    ) {
        this.htmlParser = htmlParser;
        this.normalizer = normalizer;
        this.objectMapper = objectMapper;
        this.timeoutMs = timeoutMs;
        this.userAgent = userAgent;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
    }

    public Optional<AggregatedLookup> lookup(String rawQuery) {
        List<String> candidates = normalizer.candidates(rawQuery);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        for (String candidate : candidates) {
            Optional<AggregatedLookup> found = lookupExact(candidate);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    public Optional<AggregatedLookup> lookupExact(String query) {
        CompletableFuture<Optional<SourceEntry>> cambridgeFuture =
                CompletableFuture.supplyAsync(() -> fetchCambridge(query), executor);
        CompletableFuture<Optional<SourceEntry>> oxfordFuture =
                CompletableFuture.supplyAsync(() -> fetchOxford(query), executor);
        CompletableFuture<Optional<SourceEntry>> freeDictFuture =
                CompletableFuture.supplyAsync(() -> fetchFreeDictionary(query), executor);
        CompletableFuture<Optional<SourceEntry>> wiktionaryFuture =
                CompletableFuture.supplyAsync(() -> fetchWiktionary(query), executor);
        CompletableFuture<LexicalRelations> lexicalRelationsFuture =
                CompletableFuture.supplyAsync(() -> fetchDatamuseLexicalRelations(query), executor);

        CompletableFuture.allOf(cambridgeFuture, oxfordFuture, freeDictFuture, wiktionaryFuture, lexicalRelationsFuture).join();

        List<SourceEntry> entries = new ArrayList<>();
        cambridgeFuture.join().ifPresent(entries::add);
        oxfordFuture.join().ifPresent(entries::add);
        freeDictFuture.join().ifPresent(entries::add);
        wiktionaryFuture.join().ifPresent(entries::add);

        entries = selectPreferredEntries(entries);
        if (entries.isEmpty()) {
            return Optional.empty();
        }

        String headword = resolveBestHeadword(entries, query);
        boolean phrase = normalizer.isPhrase(headword);

        String ipaUk = firstNonBlank(entries.stream().map(e -> e.ipaUk).toList());
        String ipaUs = firstNonBlank(entries.stream().map(e -> e.ipaUs).toList());
        String audioUk = firstNonBlank(entries.stream().map(e -> e.audioUkUrl).toList());
        String audioUs = firstNonBlank(entries.stream().map(e -> e.audioUsUrl).toList());

        List<String> sources = entries.stream().map(e -> e.sourceName).distinct().toList();

        LinkedHashSet<String> collocations = new LinkedHashSet<>();
        LinkedHashSet<String> synonyms = new LinkedHashSet<>();
        LinkedHashSet<String> antonyms = new LinkedHashSet<>();
        List<IdiomDto> idioms = new ArrayList<>();
        Set<String> seenIdioms = new HashSet<>();
        List<String> poolExamples = new ArrayList<>();

        for (SourceEntry e : entries) {
            collocations.addAll(e.collocations);
            synonyms.addAll(e.synonyms);
            antonyms.addAll(e.antonyms);
            poolExamples.addAll(e.extraExamples);
            for (IdiomDto idm : e.idioms) {
                String k = idm.phrase().toLowerCase(Locale.ROOT);
                if (seenIdioms.add(k)) {
                    idioms.add(idm);
                }
            }
        }

        List<RankedSense> ranked = rankAndEnsureExamples(entries, poolExamples);
        if (ranked.isEmpty()) {
            return Optional.empty();
        }

        LexicalRelations lexicalRelations = lexicalRelationsFuture.join();
        // Datamuse/WordNet relations are word-level. Use them only as a fallback,
        // never as synonyms of every individual sense.
        if (synonyms.isEmpty()) {
            synonyms.addAll(lexicalRelations.synonyms());
        }
        if (antonyms.isEmpty()) {
            antonyms.addAll(lexicalRelations.antonyms());
        }
        synonyms.remove(headword.toLowerCase(Locale.ROOT));
        antonyms.remove(headword.toLowerCase(Locale.ROOT));

        String bestCefr = ranked.stream()
                .map(RankedSense::cefrLevel)
                .filter(Objects::nonNull)
                .min(Comparator.comparingInt(DictionaryClient::cefrOrder))
                .orElse(null);

        List<ParsedRelated> relations = phrase ? List.of() : fetchWordFamily(headword);

        return Optional.of(new AggregatedLookup(
                headword,
                phrase,
                ipaUk,
                ipaUs,
                audioUk,
                audioUs,
                bestCefr,
                sources,
                collocations.stream().limit(12).toList(),
                synonyms.stream().limit(12).toList(),
                idioms.stream().limit(6).toList(),
                ranked,
                relations,
                antonyms.stream().limit(12).toList()
        ));
    }

    public List<String> findSimilarSuggestions(String rawQuery) {
        String cleaned = normalizer.clean(rawQuery);
        if (cleaned.isEmpty()) {
            return List.of();
        }

        List<String> searchTerms = new ArrayList<>();
        searchTerms.add(cleaned);
        String[] tokens = cleaned.split(" ");
        if (tokens.length >= 2) {
            // Also search prefix without last word (e.g. "look forward for" -> "look forward")
            String prefix = String.join(" ", Arrays.copyOf(tokens, tokens.length - 1));
            if (prefix.length() >= 3) {
                searchTerms.add(prefix);
            }
            String firstBase = normalizer.lemmatizeSingle(tokens[0]);
            if (!firstBase.equals(tokens[0])) {
                searchTerms.add(firstBase + cleaned.substring(tokens[0].length()));
            }
        }

        List<CompletableFuture<List<String>>> futures = new ArrayList<>();
        for (String term : searchTerms) {
            futures.add(CompletableFuture.supplyAsync(() -> fetchCambridgeAutocomplete(term), executor));
            futures.add(CompletableFuture.supplyAsync(() -> fetchOxfordAutocomplete(term), executor));
            futures.add(CompletableFuture.supplyAsync(() -> fetchDatamuseSuggestions(term), executor));
        }

        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();

        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (CompletableFuture<List<String>> f : futures) {
            all.addAll(f.join());
        }

        return all.stream()
                .map(this::cleanSuggestion)
                .filter(s -> !s.isBlank() && !s.equalsIgnoreCase(cleaned))
                .distinct()
                .sorted(Comparator.comparingInt(s -> suggestionDistance(cleaned, s)))
                .limit(8)
                .toList();
    }

    public Map<String, Double> fetchFrequencies(Collection<String> rawTerms) {
        List<String> terms = rawTerms.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank() && s.length() <= 80)
                .distinct()
                .toList();
        Map<String, CompletableFuture<Optional<Double>>> futures = new LinkedHashMap<>();
        for (String term : terms) {
            futures.put(term, CompletableFuture.supplyAsync(() -> frequencyForTerm(term), executor));
        }
        CompletableFuture.allOf(futures.values().toArray(CompletableFuture[]::new)).join();
        Map<String, Double> result = new LinkedHashMap<>();
        futures.forEach((term, future) -> future.join().ifPresent(frequency -> result.put(term, frequency)));
        return result;
    }

    private Optional<Double> frequencyForTerm(String term) {
        Optional<Double> cached = frequencyCache.get(term);
        if (cached != null) {
            return cached;
        }
        Optional<Double> result = requestFrequency(term);
        result.ifPresent(frequency -> frequencyCache.put(term, Optional.of(frequency)));
        return result;
    }

    private Optional<Double> requestFrequency(String term) {
        try {
            String url = "https://api.datamuse.com/words?sp=" + encodeQuery(term) + "&qe=sp&md=f&max=1";
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("[")) {
                return Optional.empty();
            }
            JsonNode array = objectMapper.readTree(body);
            if (!array.isArray() || array.isEmpty()) {
                return Optional.empty();
            }
            for (JsonNode tag : array.get(0).path("tags")) {
                String value = tag.asText("");
                if (value.startsWith("f:")) {
                    return Optional.of(Double.parseDouble(value.substring(2)));
                }
            }
        } catch (Exception e) {
            log.debug("Datamuse frequency lookup failed for '{}': {}", term, e.getMessage());
        }
        return Optional.empty();
    }

    private LexicalRelations fetchDatamuseLexicalRelations(String query) {
        return new LexicalRelations(
                fetchDatamuseLexicalRelation("syn", query),
                fetchDatamuseLexicalRelation("ant", query)
        );
    }

    private List<String> fetchDatamuseLexicalRelation(String relation, String query) {
        try {
            String url = "https://api.datamuse.com/words?rel_" + relation + "=" + encodeQuery(query) + "&max=12";
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("[")) {
                return List.of();
            }
            LinkedHashSet<String> result = new LinkedHashSet<>();
            for (JsonNode node : objectMapper.readTree(body)) {
                String word = node.path("word").asText("").trim().toLowerCase(Locale.ROOT);
                if (!word.isBlank() && word.length() <= 80 && !word.equalsIgnoreCase(query)) {
                    result.add(word);
                }
            }
            return result.stream().limit(12).toList();
        } catch (Exception e) {
            log.debug("Datamuse {} lookup failed for '{}': {}", relation, query, e.getMessage());
            return List.of();
        }
    }

    public List<ParsedRelated> fetchWordFamily(String headword) {
        String base = headword.toLowerCase(Locale.ROOT).trim();
        if (base.length() < 3 || base.contains(" ")) {
            return List.of();
        }
        String stem = deriveStem(base);
        String url1 = "https://api.datamuse.com/words?sp=" + encodeQuery(stem + "*") + "&md=pf&max=35";
        String url2 = "https://api.datamuse.com/words?sp=" + encodeQuery("*" + stem + "*") + "&md=pf&max=35";

        CompletableFuture<String> f1 = CompletableFuture.supplyAsync(() -> getBody(url1), executor);
        CompletableFuture<String> f2 = CompletableFuture.supplyAsync(() -> getBody(url2), executor);
        CompletableFuture.allOf(f1, f2).join();

        Map<String, CandidateDerivative> candidates = new LinkedHashMap<>();
        parseDatamuseDerivatives(f1.join(), base, stem, candidates);
        parseDatamuseDerivatives(f2.join(), base, stem, candidates);

        // Pick diverse parts of speech first, sorted by frequency
        List<CandidateDerivative> selected = candidates.values().stream()
                .sorted(Comparator.comparingDouble(CandidateDerivative::frequency).reversed())
                .limit(8)
                .toList();

        if (selected.isEmpty()) {
            return List.of();
        }

        List<CompletableFuture<ParsedRelated>> enriched = selected.stream()
                .map(c -> CompletableFuture.supplyAsync(() -> enrichDerivative(c), executor))
                .toList();

        CompletableFuture.allOf(enriched.toArray(CompletableFuture[]::new)).join();
        return enriched.stream().map(CompletableFuture::join).toList();
    }

    private ParsedRelated enrichDerivative(CandidateDerivative cand) {
        Optional<SourceEntry> freeDict = fetchFreeDictionary(cand.word());
        String def = null;
        String ex = null;
        String pos = cand.pos();
        if (freeDict.isPresent()) {
            for (ParsedSense s : freeDict.get().senses) {
                if (def == null) {
                    def = s.definition();
                    if (pos == null || pos.isBlank()) {
                        pos = s.partOfSpeech();
                    }
                }
                if (!s.examples().isEmpty()) {
                    def = s.definition();
                    ex = s.examples().get(0);
                    if (s.partOfSpeech() != null) {
                        pos = s.partOfSpeech();
                    }
                    break;
                }
            }
        }
        return new ParsedRelated(cand.word(), pos, "DERIVATION", def, ex, cand.frequency());
    }

    private void parseDatamuseDerivatives(
            String json,
            String base,
            String stem,
            Map<String, CandidateDerivative> out
    ) {
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            JsonNode arr = objectMapper.readTree(json);
            if (!arr.isArray()) {
                return;
            }
            for (JsonNode node : arr) {
                String word = node.path("word").asText("").trim().toLowerCase(Locale.ROOT);
                if (word.isEmpty() || word.equals(base) || word.contains(" ") || word.length() < 4) {
                    continue;
                }
                if (!isGenuineDerivative(base, stem, word)) {
                    continue;
                }
                // Skip simple plural/inflected forms of the same word or plural gerunds
                if (word.endsWith("ings") || normalizer.lemmatizeSingle(word).equals(base)) {
                    continue;
                }
                String pos = null;
                double freq = 0;
                for (JsonNode tagNode : node.path("tags")) {
                    String tag = tagNode.asText("");
                    if (tag.startsWith("f:")) {
                        try {
                            freq = Double.parseDouble(tag.substring(2));
                        } catch (NumberFormatException ignored) {}
                    } else if (pos == null && Set.of("n", "v", "adj", "adv").contains(tag)) {
                        pos = expandDatamusePos(tag);
                    }
                }
                if (freq < 0.05 || pos == null) {
                    continue;
                }
                out.putIfAbsent(word, new CandidateDerivative(word, pos, freq));
            }
        } catch (Exception e) {
            log.debug("Datamuse parse error: {}", e.getMessage());
        }
    }

    static boolean isGenuineDerivative(String base, String stem, String candidate) {
        int idx = candidate.indexOf(stem);
        if (idx < 0) {
            return false;
        }
        String prefix = candidate.substring(0, idx);
        if (!prefix.isEmpty() && !DERIVATION_PREFIXES.contains(prefix)) {
            return false;
        }
        String suffix = candidate.substring(idx + stem.length());
        if (suffix.isEmpty() && !prefix.isEmpty()) {
            return true;
        }
        // Check common English derivational/inflectional endings so we don't accept random unrelated stems
        return suffix.matches("^(e|s|es|ed|ing|er|or|ers|ors|able|ible|ably|ibly|ability|ableness|ly|ness|ment|ments|tion|ation|sion|ity|al|ally|ful|fully|less|lessly|lessness|ous|ive|ively|ize|ise|y|ic|ical|ary|ory|en|ist|ism)$")
                || candidate.startsWith(base);
    }

    private static String deriveStem(String base) {
        if (base.length() > 4 && (base.endsWith("e") || base.endsWith("y"))) {
            return base.substring(0, base.length() - 1);
        }
        return base;
    }

    private static String expandDatamusePos(String tag) {
        return switch (tag) {
            case "n" -> "noun";
            case "v" -> "verb";
            case "adj" -> "adjective";
            case "adv" -> "adverb";
            default -> tag;
        };
    }

    private Optional<SourceEntry> fetchCambridge(String query) {
        try {
            String slug = query.replace(' ', '-');
            String url = "https://dictionary.cambridge.org/dictionary/english/" + encodePathSegment(slug);
            String html = getBody(url);
            if (html == null) {
                return Optional.empty();
            }
            Document doc = Jsoup.parse(html, url);
            return htmlParser.parseCambridge(doc, query);
        } catch (Exception e) {
            log.debug("Cambridge lookup failed for '{}': {}", query, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SourceEntry> fetchOxford(String query) {
        try {
            String url = "https://www.oxfordlearnersdictionaries.com/search/english/?q=" + encodeQuery(query);
            String html = getBody(url);
            if (html == null) {
                return Optional.empty();
            }
            Document doc = Jsoup.parse(html, url);
            return htmlParser.parseOxford(doc, query);
        } catch (Exception e) {
            log.debug("Oxford lookup failed for '{}': {}", query, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SourceEntry> fetchFreeDictionary(String query) {
        try {
            String url = "https://api.dictionaryapi.dev/api/v2/entries/en/" + encodePathSegment(query);
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("[")) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(body);
            if (!root.isArray() || root.isEmpty()) {
                return Optional.empty();
            }

            SourceEntry entry = new SourceEntry();
            entry.sourceName = "FreeDict";

            int idx = 0;
            for (JsonNode item : root) {
                if (entry.resolvedHeadword == null) {
                    entry.resolvedHeadword = item.path("word").asText(query).toLowerCase(Locale.ROOT);
                }
                for (JsonNode ph : item.path("phonetics")) {
                    String text = ph.path("text").asText("");
                    String audio = ph.path("audio").asText("");
                    if (audio.contains("-uk") && entry.audioUkUrl == null) {
                        entry.audioUkUrl = audio;
                        if (!text.isBlank()) entry.ipaUk = text;
                    } else if (audio.contains("-us") && entry.audioUsUrl == null) {
                        entry.audioUsUrl = audio;
                        if (!text.isBlank()) entry.ipaUs = text;
                    } else {
                        if (entry.ipaUs == null && !text.isBlank()) entry.ipaUs = text;
                        if (entry.audioUsUrl == null && !audio.isBlank()) entry.audioUsUrl = audio;
                    }
                }
                for (JsonNode meaning : item.path("meanings")) {
                    String pos = meaning.path("partOfSpeech").asText(null);
                    for (JsonNode syn : meaning.path("synonyms")) {
                        String s = syn.asText("").trim().toLowerCase(Locale.ROOT);
                        if (!s.isEmpty() && entry.synonyms.size() < 10) {
                            entry.synonyms.add(s);
                        }
                    }
                    for (JsonNode ant : meaning.path("antonyms")) {
                        String a = ant.asText("").trim().toLowerCase(Locale.ROOT);
                        if (!a.isEmpty() && entry.antonyms.size() < 10) {
                            entry.antonyms.add(a);
                        }
                    }
                    for (JsonNode defNode : meaning.path("definitions")) {
                        String def = defNode.path("definition").asText("").trim();
                        if (def.isEmpty()) continue;
                        if (def.endsWith(":")) def = def.substring(0, def.length() - 1).trim();
                        List<String> exs = new ArrayList<>();
                        String ex = defNode.path("example").asText("").trim();
                        if (!ex.isEmpty()) {
                            exs.add(ex);
                        }
                        LinkedHashSet<String> senseSynonyms = jsonTextSet(defNode.path("synonyms"));
                        LinkedHashSet<String> senseAntonyms = jsonTextSet(defNode.path("antonyms"));
                        entry.senses.add(new ParsedSense(
                                pos, null, null, def, exs, "FreeDict", idx++,
                                senseSynonyms.stream().limit(8).toList(),
                                senseAntonyms.stream().limit(8).toList()
                        ));
                    }
                }
            }
            return entry.senses.isEmpty() ? Optional.empty() : Optional.of(entry);
        } catch (Exception e) {
            log.debug("FreeDict lookup failed for '{}': {}", query, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SourceEntry> fetchWiktionary(String query) {
        try {
            String slug = query.replace(' ', '_');
            String url = "https://en.wiktionary.org/api/rest_v1/page/definition/" + encodePathSegment(slug);
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("{")) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode en = root.path("en");
            if (!en.isArray() || en.isEmpty()) {
                return Optional.empty();
            }
            SourceEntry entry = new SourceEntry();
            entry.sourceName = "Wiktionary";
            entry.resolvedHeadword = query;

            int idx = 0;
            for (JsonNode group : en) {
                String pos = group.path("partOfSpeech").asText(null);
                if (pos != null) {
                    pos = pos.toLowerCase(Locale.ROOT);
                }
                for (JsonNode defNode : group.path("definitions")) {
                    String rawHtml = defNode.path("definition").asText("");
                    String def = Jsoup.parse(rawHtml).text().trim();
                    if (def.isEmpty()) continue;
                    if (def.endsWith(":")) def = def.substring(0, def.length() - 1).trim();
                    if (def.length() < 3) continue;

                    LinkedHashSet<String> examples = new LinkedHashSet<>();
                    for (JsonNode exNode : defNode.path("examples")) {
                        String ex = Jsoup.parse(exNode.asText("")).text().trim();
                        if (!ex.isEmpty() && examples.size() < 4) {
                            examples.add(ex);
                        }
                    }
                    entry.senses.add(new ParsedSense(pos, null, null, def, List.copyOf(examples), "Wiktionary", idx++));
                }
            }
            return entry.senses.isEmpty() ? Optional.empty() : Optional.of(entry);
        } catch (Exception e) {
            log.debug("Wiktionary lookup failed for '{}': {}", query, e.getMessage());
            return Optional.empty();
        }
    }

    private List<String> fetchCambridgeAutocomplete(String query) {
        try {
            String url = "https://dictionary.cambridge.org/autocomplete/amp?dataset=english&q=" + encodeQuery(query);
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("[")) {
                return List.of();
            }
            JsonNode arr = objectMapper.readTree(body);
            List<String> out = new ArrayList<>();
            for (JsonNode n : arr) {
                String w = n.path("word").asText("").trim();
                if (!w.isEmpty()) out.add(w);
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<String> fetchOxfordAutocomplete(String query) {
        try {
            String url = "https://www.oxfordlearnersdictionaries.com/autocomplete/english/?q=" + encodeQuery(query) + "&contentType=application/json";
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("{")) {
                return List.of();
            }
            JsonNode results = objectMapper.readTree(body).path("results");
            List<String> out = new ArrayList<>();
            for (JsonNode n : results) {
                String w = n.path("searchtext").asText("").trim();
                if (!w.isEmpty()) out.add(w);
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<String> fetchDatamuseSuggestions(String query) {
        try {
            String url = "https://api.datamuse.com/sug?s=" + encodeQuery(query) + "&max=10";
            String body = getBody(url);
            if (body == null || !body.trim().startsWith("[")) {
                return List.of();
            }
            JsonNode arr = objectMapper.readTree(body);
            List<String> out = new ArrayList<>();
            for (JsonNode n : arr) {
                String w = n.path("word").asText("").trim();
                if (!w.isEmpty()) out.add(w);
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    List<RankedSense> rankAndEnsureExamples(List<SourceEntry> entries, List<String> poolExamples) {
        List<MutableSense> merged = new ArrayList<>();

        for (SourceEntry entry : entries) {
            for (ParsedSense s : entry.senses) {
                int score = computeImportance(s);
                Optional<MutableSense> dup = merged.stream()
                        .filter(m -> areSimilarDefinitions(m.pos, m.definition, s.partOfSpeech(), s.definition()))
                        .findFirst();
                if (dup.isPresent()) {
                    MutableSense existing = dup.get();
                    existing.examples.addAll(s.examples());
                    existing.synonyms.addAll(s.synonyms());
                    existing.antonyms.addAll(s.antonyms());
                    if (existing.cefr == null && s.cefrLevel() != null) {
                        existing.cefr = s.cefrLevel();
                    }
                    if (existing.grammar == null && s.grammarInfo() != null) {
                        existing.grammar = s.grammarInfo();
                    }
                    if (score > existing.score) {
                        existing.score = score;
                        existing.source = s.source();
                        existing.definition = s.definition();
                    }
                } else {
                    MutableSense ms = new MutableSense();
                    ms.pos = s.partOfSpeech();
                    ms.cefr = s.cefrLevel();
                    ms.grammar = s.grammarInfo();
                    ms.definition = s.definition();
                    ms.examples.addAll(s.examples());
                    ms.synonyms.addAll(s.synonyms());
                    ms.antonyms.addAll(s.antonyms());
                    ms.source = s.source();
                    ms.score = score;
                    merged.add(ms);
                }
            }
        }

        // Attach extra examples if a high-ranking sense lacks one and pool has unused examples
        int poolIdx = 0;
        for (MutableSense ms : merged) {
            if (ms.examples.isEmpty() && poolIdx < poolExamples.size()) {
                ms.examples.add(poolExamples.get(poolIdx++));
            }
        }

        return merged.stream()
                .sorted(Comparator.comparingInt((MutableSense m) -> m.score).reversed())
                .limit(12)
                .map(m -> new RankedSense(
                        m.pos,
                        m.cefr,
                        m.grammar,
                        m.definition,
                        m.examples.stream().limit(4).toList(),
                        m.source,
                        m.score,
                        m.synonyms.stream().limit(8).toList(),
                        m.antonyms.stream().limit(8).toList()
                ))
                .toList();
    }

    private int computeImportance(ParsedSense s) {
        int base = switch (s.source()) {
            case "Oxford" -> 42;
            case "Cambridge" -> 40;
            case "FreeDict" -> 22;
            case "Wiktionary" -> 18;
            default -> 10;
        };
        int cefrBonus = switch (s.cefrLevel() == null ? "" : s.cefrLevel()) {
            case "A1" -> 24;
            case "A2" -> 20;
            case "B1" -> 16;
            case "B2" -> 12;
            case "C1" -> 8;
            case "C2" -> 4;
            default -> 0;
        };
        int exampleBonus = s.examples().isEmpty() ? 0 : 20;
        int posPenalty = Math.min(s.positionInSource(), 10) * 3;
        return base + cefrBonus + exampleBonus - posPenalty;
    }

    private static boolean areSimilarDefinitions(String posA, String defA, String posB, String defB) {
        if (posA != null && posB != null && !posA.equalsIgnoreCase(posB)) {
            return false;
        }
        Set<String> tokensA = significantTokens(defA);
        Set<String> tokensB = significantTokens(defB);
        if (tokensA.isEmpty() || tokensB.isEmpty()) {
            return defA.equalsIgnoreCase(defB);
        }
        long overlap = tokensA.stream().filter(tokensB::contains).count();
        double jaccard = (double) overlap / Math.min(tokensA.size(), tokensB.size());
        return jaccard >= 0.72;
    }

    private static Set<String> significantTokens(String text) {
        Set<String> stop = Set.of("a", "an", "the", "of", "to", "in", "on", "or", "and", "that", "which", "is", "for", "with", "something", "someone", "somebody");
        Set<String> out = new HashSet<>();
        for (String t : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").split("\\s+")) {
            if (t.length() > 2 && !stop.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    static List<SourceEntry> selectPreferredEntries(List<SourceEntry> entries) {
        for (String preferred : SOURCE_PRIORITY) {
            List<SourceEntry> selected = entries.stream()
                    .filter(e -> preferred.equals(e.sourceName) && !e.senses.isEmpty())
                    .toList();
            if (!selected.isEmpty()) {
                return selected;
            }
        }
        return List.of();
    }

    private static String resolveBestHeadword(List<SourceEntry> entries, String fallback) {
        for (String pref : List.of("Oxford", "Cambridge", "FreeDict", "Wiktionary")) {
            for (SourceEntry e : entries) {
                if (e.sourceName.equals(pref) && e.resolvedHeadword != null && !e.resolvedHeadword.isBlank()) {
                    String cleaned = CambridgeOxfordParser.stripPlaceholders(e.resolvedHeadword);
                    if (!cleaned.isBlank()) {
                        return cleaned;
                    }
                }
            }
        }
        return fallback;
    }

    private static int cefrOrder(String c) {
        return switch (c) {
            case "A1" -> 1;
            case "A2" -> 2;
            case "B1" -> 3;
            case "B2" -> 4;
            case "C1" -> 5;
            case "C2" -> 6;
            default -> 99;
        };
    }

    private String cleanSuggestion(String s) {
        if (s == null) return "";
        return s.replaceAll("\\((something|someone|somebody)\\)", "")
                .replaceAll("\\b(something|someone|somebody)\\b", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static int suggestionDistance(String a, String b) {
        String la = a.toLowerCase(Locale.ROOT);
        String lb = b.toLowerCase(Locale.ROOT);
        int dist = levenshtein(la, lb);
        if (lb.startsWith(la) || la.startsWith(lb)) {
            dist -= 2;
        }
        return dist;
    }

    private static int levenshtein(String a, String b) {
        int[] dp = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) dp[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int prev = dp[0];
            dp[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int tmp = dp[j];
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                dp[j] = Math.min(Math.min(dp[j] + 1, dp[j - 1] + 1), prev + cost);
                prev = tmp;
            }
        }
        return dp[b.length()];
    }

    private String getBody(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("User-Agent", userAgent)
                    .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .GET()
                    .build();
            // HttpRequest.timeout does not reliably cover a stalled response body.
            // A hard deadline keeps one slow dictionary from blocking the whole enrichment queue.
            HttpResponse<String> resp = httpClient
                    .sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .join();
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                return resp.body();
            }
            return null;
        } catch (Exception e) {
            log.debug("HTTP GET failed for {}: {}", url, e.getMessage());
            return null;
        }
    }

    private static LinkedHashSet<String> jsonTextSet(JsonNode array) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (JsonNode node : array) {
            String value = node.asText("").trim().toLowerCase(Locale.ROOT);
            if (!value.isBlank() && value.length() <= 100) {
                result.add(value);
            }
        }
        return result;
    }

    private static String firstNonBlank(List<String> values) {
        return values.stream().filter(v -> v != null && !v.isBlank()).findFirst().orElse(null);
    }

    private static String encodePathSegment(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encodeQuery(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private record CandidateDerivative(String word, String pos, double frequency) {}

    private static final class MutableSense {
        String pos;
        String cefr;
        String grammar;
        String definition;
        final LinkedHashSet<String> examples = new LinkedHashSet<>();
        final LinkedHashSet<String> synonyms = new LinkedHashSet<>();
        final LinkedHashSet<String> antonyms = new LinkedHashSet<>();
        String source;
        int score;
    }
}
