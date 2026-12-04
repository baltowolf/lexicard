package com.lexicard.dictionary;

import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

@Component
public class WordNormalizer {

    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern EDGE_PUNCT = Pattern.compile("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$");

    private static final Map<String, String> IRREGULARS = Map.ofEntries(
            // Verbs
            Map.entry("am", "be"), Map.entry("is", "be"), Map.entry("are", "be"),
            Map.entry("was", "be"), Map.entry("were", "be"), Map.entry("been", "be"), Map.entry("being", "be"),
            Map.entry("had", "have"), Map.entry("has", "have"), Map.entry("having", "have"),
            Map.entry("did", "do"), Map.entry("does", "do"), Map.entry("done", "do"), Map.entry("doing", "do"),
            Map.entry("said", "say"), Map.entry("says", "say"),
            Map.entry("went", "go"), Map.entry("goes", "go"), Map.entry("gone", "go"), Map.entry("going", "go"),
            Map.entry("got", "get"), Map.entry("gotten", "get"), Map.entry("getting", "get"),
            Map.entry("made", "make"), Map.entry("making", "make"),
            Map.entry("knew", "know"), Map.entry("known", "know"),
            Map.entry("thought", "think"),
            Map.entry("took", "take"), Map.entry("taken", "take"), Map.entry("taking", "take"),
            Map.entry("saw", "see"), Map.entry("seen", "see"),
            Map.entry("came", "come"), Map.entry("coming", "come"),
            Map.entry("gave", "give"), Map.entry("given", "give"), Map.entry("giving", "give"),
            Map.entry("found", "find"),
            Map.entry("told", "tell"),
            Map.entry("became", "become"), Map.entry("becoming", "become"),
            Map.entry("left", "leave"), Map.entry("leaving", "leave"),
            Map.entry("felt", "feel"),
            Map.entry("brought", "bring"),
            Map.entry("began", "begin"), Map.entry("begun", "begin"), Map.entry("beginning", "begin"),
            Map.entry("kept", "keep"),
            Map.entry("held", "hold"),
            Map.entry("wrote", "write"), Map.entry("written", "write"), Map.entry("writing", "write"),
            Map.entry("stood", "stand"),
            Map.entry("heard", "hear"),
            Map.entry("meant", "mean"),
            Map.entry("met", "meet"),
            Map.entry("ran", "run"), Map.entry("running", "run"),
            Map.entry("paid", "pay"),
            Map.entry("sat", "sit"), Map.entry("sitting", "sit"),
            Map.entry("spoke", "speak"), Map.entry("spoken", "speak"),
            Map.entry("lied", "lie"), Map.entry("lain", "lie"), Map.entry("lying", "lie"),
            Map.entry("led", "lead"),
            Map.entry("grew", "grow"), Map.entry("grown", "grow"),
            Map.entry("lost", "lose"), Map.entry("losing", "lose"),
            Map.entry("fell", "fall"), Map.entry("fallen", "fall"),
            Map.entry("sent", "send"),
            Map.entry("built", "build"),
            Map.entry("understood", "understand"),
            Map.entry("drew", "draw"), Map.entry("drawn", "draw"),
            Map.entry("broke", "break"), Map.entry("broken", "break"),
            Map.entry("spent", "spend"),
            Map.entry("rose", "rise"), Map.entry("risen", "rise"),
            Map.entry("drove", "drive"), Map.entry("driven", "drive"), Map.entry("driving", "drive"),
            Map.entry("bought", "buy"),
            Map.entry("wore", "wear"), Map.entry("worn", "wear"),
            Map.entry("chose", "choose"), Map.entry("chosen", "choose"),
            Map.entry("ate", "eat"), Map.entry("eaten", "eat"),
            Map.entry("taught", "teach"),
            Map.entry("caught", "catch"),
            Map.entry("fought", "fight"),
            Map.entry("forgot", "forget"), Map.entry("forgotten", "forget"),
            Map.entry("forgave", "forgive"), Map.entry("forgiven", "forgive"),
            Map.entry("threw", "throw"), Map.entry("thrown", "throw"),
            Map.entry("blew", "blow"), Map.entry("blown", "blow"),
            Map.entry("flew", "fly"), Map.entry("flown", "fly"),
            Map.entry("kicked", "kick"),
            Map.entry("shook", "shake"), Map.entry("shaken", "shake"),
            Map.entry("stole", "steal"), Map.entry("stolen", "steal"),
            Map.entry("swam", "swim"), Map.entry("swum", "swim"),
            Map.entry("woke", "wake"), Map.entry("woken", "wake"),
            Map.entry("won", "win"), Map.entry("winning", "win"),
            Map.entry("slept", "sleep"),
            Map.entry("swept", "sweep"),
            Map.entry("wept", "weep"),
            Map.entry("dug", "dig"),
            Map.entry("hung", "hang"),
            Map.entry("stuck", "stick"),
            Map.entry("struck", "strike"),
            Map.entry("swore", "swear"), Map.entry("sworn", "swear"),
            Map.entry("tore", "tear"), Map.entry("torn", "tear"),
            Map.entry("bore", "bear"), Map.entry("borne", "bear"),
            Map.entry("bent", "bend"),
            Map.entry("lent", "lend"),
            Map.entry("dealt", "deal"),
            Map.entry("froze", "freeze"), Map.entry("frozen", "freeze"),
            Map.entry("hid", "hide"), Map.entry("hidden", "hide"),
            Map.entry("bit", "bite"), Map.entry("bitten", "bite"),
            Map.entry("rode", "ride"), Map.entry("ridden", "ride"),
            Map.entry("sang", "sing"), Map.entry("sung", "sing"),
            Map.entry("rang", "ring"), Map.entry("rung", "ring"),
            Map.entry("sank", "sink"), Map.entry("sunk", "sink"),
            Map.entry("drank", "drink"), Map.entry("drunk", "drink"),
            Map.entry("shrank", "shrink"), Map.entry("shrunk", "shrink"),
            Map.entry("sprang", "spring"), Map.entry("sprung", "spring"),
            Map.entry("sold", "sell"),
            Map.entry("sought", "seek"),
            Map.entry("fed", "feed"),
            Map.entry("fled", "flee"),
            Map.entry("bled", "bleed"),
            Map.entry("bred", "breed"),
            Map.entry("sped", "speed"),
            Map.entry("lit", "light"),
            Map.entry("shot", "shoot"),
            Map.entry("slid", "slide"),
            // Irregular nouns / adjectives
            Map.entry("children", "child"),
            Map.entry("men", "man"),
            Map.entry("women", "woman"),
            Map.entry("people", "person"),
            Map.entry("feet", "foot"),
            Map.entry("teeth", "tooth"),
            Map.entry("geese", "goose"),
            Map.entry("mice", "mouse"),
            Map.entry("oxen", "ox"),
            Map.entry("leaves", "leaf"),
            Map.entry("knives", "knife"),
            Map.entry("wives", "wife"),
            Map.entry("lives", "life"),
            Map.entry("wolves", "wolf"),
            Map.entry("shelves", "shelf"),
            Map.entry("halves", "half"),
            Map.entry("criteria", "criterion"),
            Map.entry("phenomena", "phenomenon"),
            Map.entry("analyses", "analysis"),
            Map.entry("crises", "crisis"),
            Map.entry("theses", "thesis"),
            Map.entry("better", "good"),
            Map.entry("best", "good"),
            Map.entry("worse", "bad"),
            Map.entry("worst", "bad")
    );

    private static final Set<String> NON_INFLECTED = Set.of(
            "news", "series", "species", "lens", "chaos", "campus", "status", "focus",
            "bus", "gas", "yes", "this", "plus", "thus", "atlas", "bias", "basis",
            "tennis", "crisis", "analysis", "thesis", "canvas", "christmas", "always",
            "morning", "evening", "ceiling", "clothing", "wedding", "feeling", "meaning",
            "meeting", "building", "painting", "drawing", "writing", "reading", "training",
            "beginning", "ending", "understanding", "nothing", "something", "anything",
            "everything", "during", "among", "bring", "sing", "ring", "king", "wing", "thing",
            "bed", "red", "need", "feed", "seed", "speed", "bleed", "breed", "deed", "heed",
            "reed", "weed", "shed", "sled", "shred", "wed", "hundred", "tired", "excited",
            "interested", "bored", "worried", "wicked", "naked", "sacred", "beloved"
    );

    private static final Set<String> SILENT_E_CH_NOUNS = Set.of(
            "ache", "cache", "headache", "toothache", "backache", "stomachache", "earache",
            "heartache", "mustache", "moustache", "avalanche", "niche", "quiche", "cliche"
    );

    public String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace('’', '\'').replace('‘', '\'').trim();
        s = EDGE_PUNCT.matcher(s).replaceAll("");
        s = MULTI_SPACE.matcher(s).replaceAll(" ").toLowerCase(Locale.ROOT);
        if (s.startsWith("to ") && s.length() > 3) {
            s = s.substring(3).trim();
        }
        return s;
    }

    public boolean isPhrase(String cleaned) {
        return cleaned.contains(" ") || cleaned.contains("-");
    }

    public List<String> candidates(String rawInput) {
        String cleaned = clean(rawInput);
        if (cleaned.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();

        if (cleaned.contains(" ")) {
            String[] parts = cleaned.split(" ");
            String firstBase = lemmatizeSingle(parts[0]);
            if (!firstBase.equals(parts[0])) {
                String rebuilt = firstBase + cleaned.substring(parts[0].length());
                out.add(rebuilt);
            }
            out.add(cleaned);
            return List.copyOf(out);
        }

        String lemma = lemmatizeSingle(cleaned);
        out.add(lemma);
        if (!lemma.equals(cleaned)) {
            out.add(cleaned);
        }
        return List.copyOf(out);
    }

    public String toBaseForm(String rawInput) {
        List<String> list = candidates(rawInput);
        return list.isEmpty() ? "" : list.get(0);
    }

    public String lemmatizeSingle(String word) {
        if (word == null || word.length() < 3) {
            return word == null ? "" : word;
        }
        String w = word.toLowerCase(Locale.ROOT);
        if (IRREGULARS.containsKey(w)) {
            return IRREGULARS.get(w);
        }
        if (NON_INFLECTED.contains(w)) {
            return w;
        }
        if (w.endsWith("ies") && w.length() > 4) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.endsWith("ied") && w.length() > 4) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.endsWith("ying") && w.length() > 5) {
            return w.substring(0, w.length() - 4) + "ie";
        }
        if (w.endsWith("ing") && w.length() > 5) {
            String stem = w.substring(0, w.length() - 3);
            if (stem.length() >= 3 && stem.charAt(stem.length() - 1) == stem.charAt(stem.length() - 2)
                    && isDoublingConsonant(stem.charAt(stem.length() - 1))) {
                return stem.substring(0, stem.length() - 1);
            }
            if (needsSilentE(stem)) {
                return stem + "e";
            }
            return stem;
        }
        if (w.endsWith("ed") && w.length() > 4) {
            String stem = w.substring(0, w.length() - 2);
            if (stem.length() >= 3 && stem.charAt(stem.length() - 1) == stem.charAt(stem.length() - 2)
                    && isDoublingConsonant(stem.charAt(stem.length() - 1))) {
                return stem.substring(0, stem.length() - 1);
            }
            if ((w.endsWith("ased") || w.endsWith("ised") || w.endsWith("osed") || w.endsWith("used"))
                    && !stem.endsWith("cus")) {
                return stem + "e";
            }
            if (stem.endsWith("cus")) {
                return stem;
            }
            if (needsSilentE(stem)) {
                return stem + "e";
            }
            return stem;
        }
        if (w.endsWith("s") && SILENT_E_CH_NOUNS.contains(w.substring(0, w.length() - 1))) {
            return w.substring(0, w.length() - 1);
        }
        if ((w.endsWith("ches") || w.endsWith("shes") || w.endsWith("sses")
                || w.endsWith("xes") || w.endsWith("zes")) && w.length() > 4) {
            return w.substring(0, w.length() - 2);
        }
        if (w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is") && w.length() > 3) {
            return w.substring(0, w.length() - 1);
        }
        return w;
    }

    private boolean isDoublingConsonant(char c) {
        return "bdgmnprt".indexOf(c) >= 0;
    }

    private boolean isVowel(char c) {
        return "aeiou".indexOf(c) >= 0;
    }

    private boolean needsSilentE(String stem) {
        if (stem.length() < 3) {
            return false;
        }
        char last = stem.charAt(stem.length() - 1);
        char prev = stem.charAt(stem.length() - 2);
        char prev2 = stem.charAt(stem.length() - 3);
        // e.g. mak(e), tak(e), giv(e), decid(e), creat(e), lov(e), us(e), hope(d)
        if (last == 'v' || last == 'c' || last == 'z') {
            return true;
        }
        // CVC pattern with short stem like mak, tak, hop, car, writ, driv, lov
        return !isVowel(last) && isVowel(prev) && !isVowel(prev2)
                && (last == 'k' || last == 'g' || last == 't' && stem.endsWith("at")
                || stem.endsWith("ov") || stem.endsWith("us") || stem.endsWith("id"));
    }
}
