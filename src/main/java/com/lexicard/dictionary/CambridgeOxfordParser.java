package com.lexicard.dictionary;

import com.lexicard.dictionary.DictionaryModels.ParsedSense;
import com.lexicard.dictionary.DictionaryModels.SourceEntry;
import com.lexicard.dto.LexicardDtos.IdiomDto;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class CambridgeOxfordParser {

    private static final String CAMBRIDGE_ORIGIN = "https://dictionary.cambridge.org";

    public Optional<SourceEntry> parseCambridge(Document doc, String expectedQuery) {
        Elements blocks = doc.select(".entry-body__el");
        if (blocks.isEmpty()) {
            return Optional.empty();
        }

        SourceEntry entry = new SourceEntry();
        entry.sourceName = "Cambridge";

        int posIdx = 0;
        for (Element block : blocks) {
            Element hwEl = block.selectFirst(".pos-header .headword, .pv-block .headword");
            String hw = hwEl != null ? cleanHeadword(hwEl.text()) : "";
            if (entry.resolvedHeadword == null && !hw.isEmpty()) {
                entry.resolvedHeadword = hw;
            }
            // Only keep Cambridge American/British dictionary blocks matching headword (skip unrelated sub-dicts if mismatched)
            if (!hw.isEmpty() && !matchesQuery(hw, expectedQuery)) {
                continue;
            }

            String pos = textOrNull(block.selectFirst(".pos-header .pos, .pv-block .pos"));
            String headerGram = textOrNull(block.selectFirst(".pos-header .gram"));

            if (entry.ipaUk == null) {
                entry.ipaUk = wrapIpa(textOrNull(block.selectFirst(".uk.dpron-i .ipa")));
            }
            if (entry.ipaUs == null) {
                entry.ipaUs = wrapIpa(textOrNull(block.selectFirst(".us.dpron-i .ipa")));
            }
            if (entry.audioUkUrl == null) {
                entry.audioUkUrl = absCambridge(attrOrNull(block.selectFirst(".uk.dpron-i audio source[type='audio/mpeg']"), "src"));
            }
            if (entry.audioUsUrl == null) {
                entry.audioUsUrl = absCambridge(attrOrNull(block.selectFirst(".us.dpron-i audio source[type='audio/mpeg']"), "src"));
            }

            for (Element defBlock : block.select(".sense-body .def-block, .pv-block > .def-block")) {
                if (defBlock.closest(".phrase-block") != null) {
                    continue;
                }
                String def = cleanDefinition(textOrNull(defBlock.selectFirst(".ddef_h .def")));
                if (def == null || isCrossReferenceOnly(def)) {
                    continue;
                }
                String cefr = normalizeCefr(textOrNull(defBlock.selectFirst(".def-info .epp-xref")));
                String gram = textOrNull(defBlock.selectFirst(".def-info .gram"));
                if (gram == null) {
                    gram = headerGram;
                }

                LinkedHashSet<String> examples = new LinkedHashSet<>();
                for (Element ex : defBlock.select(".def-body .examp .eg")) {
                    String t = ex.text().trim();
                    if (!t.isEmpty()) {
                        examples.add(t);
                    }
                }

                LinkedHashSet<String> senseSynonyms = lexicalItems(defBlock,
                        ".daccord_b ul.hul-u li.t-i > a, .synonyms .t-i > a");
                LinkedHashSet<String> senseAntonyms = lexicalItems(defBlock,
                        ".antonyms .t-i > a, .opposites .t-i > a, [data-tab='antonyms'] .t-i > a");
                entry.senses.add(new ParsedSense(
                        pos,
                        cefr,
                        gram,
                        def,
                        List.copyOf(examples),
                        "Cambridge",
                        posIdx++,
                        senseSynonyms.stream().limit(8).toList(),
                        senseAntonyms.stream().limit(8).toList()
                ));
            }

            // Extra examples
            for (Element ex : block.select(".daccord_b ul li.eg")) {
                String t = ex.text().trim();
                if (!t.isEmpty() && entry.extraExamples.size() < 6) {
                    entry.extraExamples.add(t);
                }
            }

            // Thesaurus synonyms
            for (Element syn : block.select(".daccord_b ul.hul-u li.t-i > a")) {
                String s = syn.text().trim().toLowerCase(Locale.ROOT);
                if (!s.isEmpty() && !s.equalsIgnoreCase(expectedQuery) && entry.synonyms.size() < 10) {
                    entry.synonyms.add(s);
                }
            }

            // Antonyms are kept separate from the broader synonym/thesaurus list.
            for (Element ant : block.select(".antonyms .t-i > a, .opposites .t-i > a, [data-tab='antonyms'] .t-i > a")) {
                String s = ant.text().trim().toLowerCase(Locale.ROOT);
                if (!s.isEmpty() && !s.equalsIgnoreCase(expectedQuery) && entry.antonyms.size() < 10) {
                    entry.antonyms.add(s);
                }
            }

            // Phrases / idioms inside block
            for (Element pb : block.select(".phrase-block")) {
                String phraseTitle = textOrNull(pb.selectFirst(".phrase-title"));
                String phraseDef = cleanDefinition(textOrNull(pb.selectFirst(".def-block .ddef_h .def")));
                String phraseEx = textOrNull(pb.selectFirst(".def-block .examp .eg"));
                if (phraseTitle != null && phraseDef != null && entry.idioms.size() < 6) {
                    entry.idioms.add(new IdiomDto(phraseTitle, phraseDef, phraseEx));
                }
            }
        }

        if (entry.senses.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    public Optional<SourceEntry> parseOxford(Document doc, String expectedQuery) {
        Element entryEl = doc.selectFirst("#entryContent .entry");
        if (entryEl == null) {
            return Optional.empty();
        }

        String hw = cleanHeadword(textOrEmpty(entryEl.selectFirst("h1.headword")));
        if (!hw.isEmpty() && !matchesQuery(hw, expectedQuery)) {
            return Optional.empty();
        }

        SourceEntry entry = new SourceEntry();
        entry.sourceName = "Oxford";
        entry.resolvedHeadword = hw.isEmpty() ? expectedQuery : hw;

        String pos = textOrNull(entryEl.selectFirst(".top-container .pos"));
        entry.ipaUk = textOrNull(entryEl.selectFirst(".phons_br .phon"));
        entry.ipaUs = textOrNull(entryEl.selectFirst(".phons_n_am .phon"));
        entry.audioUkUrl = attrOrNull(entryEl.selectFirst(".pron-uk[data-src-mp3]"), "data-src-mp3");
        entry.audioUsUrl = attrOrNull(entryEl.selectFirst(".pron-us[data-src-mp3]"), "data-src-mp3");

        int posIdx = 0;
        for (Element sense : entryEl.select("ol.senses_multiple > li.sense, ol.sense_single > li.sense")) {
            if (sense.closest(".idioms, .phrasal_verb_links") != null) {
                continue;
            }
            String def = cleanDefinition(textOrNull(sense.selectFirst("> .def")));
            if (def == null || isCrossReferenceOnly(def)) {
                continue;
            }
            String cefr = normalizeCefr(sense.attr("cefr"));
            String gram = textOrNull(sense.selectFirst("> .grammar"));

            LinkedHashSet<String> examples = new LinkedHashSet<>();
            for (Element ex : sense.select("> ul.examples li .x, [unbox=extra_examples] ul.examples li .unx")) {
                String t = cleanOxfordExample(ex.text());
                if (!t.isEmpty() && examples.size() < 5) {
                    examples.add(t);
                }
            }

            LinkedHashSet<String> senseSynonyms = lexicalItems(sense,
                    "[unbox=synonyms] .body > .unbox, .synonyms .body > .unbox");
            LinkedHashSet<String> senseAntonyms = lexicalItems(sense,
                    "[unbox=opposites] .body > .unbox, [unbox=antonyms] .body > .unbox, .opposites .body > .unbox, .antonyms .body > .unbox");
            senseSynonyms.removeIf(s -> s.equalsIgnoreCase(expectedQuery));
            senseAntonyms.removeIf(s -> s.equalsIgnoreCase(expectedQuery));
            entry.senses.add(new ParsedSense(
                    pos,
                    cefr,
                    gram,
                    def,
                    List.copyOf(examples),
                    "Oxford",
                    posIdx++,
                    senseSynonyms.stream().limit(8).toList(),
                    senseAntonyms.stream().limit(8).toList()
            ));
        }

        // Collocations
        for (Element col : entryEl.select("[unbox=snippet] .collocs_list li")) {
            String t = col.text().trim();
            if (!t.isEmpty() && entry.collocations.size() < 12) {
                entry.collocations.add(t);
            }
        }

        // Synonyms
        for (Element synBox : entryEl.select("[unbox=synonyms] .body > .unbox")) {
            String txt = synBox.text().trim();
            if (txt.contains("▪")) {
                for (String part : txt.split("▪")) {
                    String clean = part.trim().toLowerCase(Locale.ROOT);
                    if (!clean.isEmpty() && !clean.equalsIgnoreCase(expectedQuery) && entry.synonyms.size() < 10) {
                        entry.synonyms.add(clean);
                    }
                }
            }
        }

        // Opposites / antonyms (Oxford places these next to the relevant sense).
        entry.antonyms.addAll(lexicalItems(entryEl,
                "[unbox=opposites] .body > .unbox, [unbox=antonyms] .body > .unbox, .opposites .body > .unbox, .antonyms .body > .unbox"));
        addWordFamilyOpposite(entryEl, entry.resolvedHeadword, entry);
        entry.antonyms.removeIf(s -> s.equalsIgnoreCase(expectedQuery));

        // Idioms
        for (Element idm : entryEl.select(".idioms .idm-g")) {
            String phrase = textOrNull(idm.selectFirst(".idm"));
            String def = cleanDefinition(textOrNull(idm.selectFirst(".def")));
            String ex = textOrNull(idm.selectFirst("ul.examples li .x"));
            if (phrase != null && def != null && entry.idioms.size() < 6) {
                entry.idioms.add(new IdiomDto(phrase.split("\\|")[0].trim(), def, ex));
            }
        }

        if (entry.senses.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    public List<String> parseOxfordSpellcheck(Document doc) {
        List<String> out = new ArrayList<>();
        for (Element a : doc.select(".result-list li a")) {
            String t = a.text().trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static void addWordFamilyOpposite(Element entryEl, String headword, SourceEntry entry) {
        for (Element word : entryEl.select("[unbox=wordfamily] .wfw")) {
            if (!word.text().trim().equalsIgnoreCase(headword)) {
                continue;
            }
            Element row = word.closest(".p");
            Element marker = row == null ? null : row.selectFirst(".wfo");
            if (marker == null) {
                continue;
            }
            String text = marker.text();
            int sign = text.indexOf("≠");
            if (sign < 0) {
                continue;
            }
            String opposite = text.substring(sign + 1)
                    .replaceAll("[()\\s]", "")
                    .trim()
                    .toLowerCase(Locale.ROOT);
            if (opposite.isBlank() || opposite.equalsIgnoreCase(headword)) {
                continue;
            }
            entry.antonyms.add(opposite);
            if (!entry.senses.isEmpty() && entry.senses.get(0).antonyms().isEmpty()) {
                ParsedSense first = entry.senses.get(0);
                entry.senses.set(0, new ParsedSense(
                        first.partOfSpeech(), first.cefrLevel(), first.grammarInfo(), first.definition(),
                        first.examples(), first.source(), first.positionInSource(), first.synonyms(),
                        List.of(opposite)));
            }
            return;
        }
    }

    private static LinkedHashSet<String> lexicalItems(Element root, String selector) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Element element : root.select(selector)) {
            String text = element.text().trim();
            String[] parts = text.contains("▪") ? text.split("▪") : new String[]{text};
            for (String part : parts) {
                String clean = part
                        .replaceAll("(?i)^(synonyms?|antonyms?|opposites?)\\s*:?\\s*", "")
                        .replaceAll("\\s+", " ")
                        .trim()
                        .toLowerCase(Locale.ROOT);
                if (!clean.isBlank() && clean.length() <= 100 && out.size() < 12) {
                    out.add(clean);
                }
            }
        }
        return out;
    }

    private static boolean matchesQuery(String headword, String expectedQuery) {
        String a = stripPlaceholders(headword.toLowerCase(Locale.ROOT).replace("-", " "));
        String b = stripPlaceholders(expectedQuery.toLowerCase(Locale.ROOT).replace("-", " "));
        return a.equals(b);
    }

    static String stripPlaceholders(String s) {
        return s.replaceAll("\\(?\\b(something|someone|somebody|sth|sb)\\b(\\s*/\\s*\\b(something|someone|somebody|sth|sb)\\b)?\\)?", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String cleanHeadword(String hw) {
        if (hw == null) {
            return "";
        }
        return hw.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isCrossReferenceOnly(String def) {
        String low = def.toLowerCase(Locale.ROOT);
        return low.startsWith("past simple of ")
                || low.startsWith("past tense of ")
                || low.startsWith("past participle of ")
                || low.startsWith("present participle of ")
                || low.startsWith("plural of ");
    }

    private static String cleanDefinition(String def) {
        if (def == null) {
            return null;
        }
        String d = def.replaceAll("\\s+", " ").trim();
        if (d.endsWith(":")) {
            d = d.substring(0, d.length() - 1).trim();
        }
        return d.isEmpty() ? null : d;
    }

    private static String cleanOxfordExample(String ex) {
        if (ex == null) {
            return "";
        }
        return ex.replaceAll("\\s+", " ").trim();
    }

    private static String normalizeCefr(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String u = raw.trim().toUpperCase(Locale.ROOT);
        return Set.of("A1", "A2", "B1", "B2", "C1", "C2").contains(u) ? u : null;
    }

    private static String wrapIpa(String ipa) {
        if (ipa == null || ipa.isBlank()) {
            return null;
        }
        String t = ipa.trim();
        return t.startsWith("/") ? t : "/" + t + "/";
    }

    private static String absCambridge(String src) {
        if (src == null || src.isBlank()) {
            return null;
        }
        return src.startsWith("http") ? src : CAMBRIDGE_ORIGIN + src;
    }

    private static String textOrNull(Element el) {
        if (el == null) {
            return null;
        }
        String t = el.text().trim();
        return t.isEmpty() ? null : t;
    }

    private static String textOrEmpty(Element el) {
        return el == null ? "" : el.text().trim();
    }

    private static String attrOrNull(Element el, String attr) {
        if (el == null) {
            return null;
        }
        String v = el.attr(attr);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
