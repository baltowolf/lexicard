package com.lexicard.dictionary;

import com.lexicard.dictionary.DictionaryModels.SourceEntry;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class CambridgeOxfordParserTest {

    private final CambridgeOxfordParser parser = new CambridgeOxfordParser();

    @Test
    void parsesCambridgeEntryWithExamplesAndCefr() {
        String html = """
                <html><body>
                <div class="entry-body__el">
                  <div class="pos-header">
                    <span class="headword"><span class="hw">reason</span></span>
                    <span class="pos">noun</span>
                    <span class="uk dpron-i">
                      <audio><source type="audio/mpeg" src="/media/uk.mp3"/></audio>
                      <span class="ipa">ˈriː.zən</span>
                    </span>
                  </div>
                  <div class="pos-body">
                    <div class="sense-body">
                      <div class="def-block">
                        <div class="ddef_h">
                          <span class="def-info"><span class="epp-xref">A2</span> <span class="gram">[ C or U ]</span></span>
                          <div class="def">the cause of an event or situation:</div>
                        </div>
                        <div class="def-body">
                          <div class="examp"><span class="eg">The reason for the delay was fog.</span></div>
                          <div class="daccord_b"><ul class="hul-u"><li class="t-i"><a>cause</a></li><li class="t-i"><a>motive</a></li></ul></div>
                          <div class="antonyms"><ul><li class="t-i"><a>unreason</a></li></ul></div>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
                </body></html>
                """;
        Document doc = Jsoup.parse(html);
        Optional<SourceEntry> parsed = parser.parseCambridge(doc, "reason");

        assertThat(parsed).isPresent();
        SourceEntry e = parsed.get();
        assertThat(e.resolvedHeadword).isEqualTo("reason");
        assertThat(e.ipaUk).isEqualTo("/ˈriː.zən/");
        assertThat(e.audioUkUrl).isEqualTo("https://dictionary.cambridge.org/media/uk.mp3");
        assertThat(e.senses).hasSize(1);
        assertThat(e.senses.get(0).cefrLevel()).isEqualTo("A2");
        assertThat(e.senses.get(0).definition()).isEqualTo("the cause of an event or situation");
        assertThat(e.senses.get(0).examples()).containsExactly("The reason for the delay was fog.");
        assertThat(e.senses.get(0).synonyms()).containsExactly("cause", "motive");
        assertThat(e.senses.get(0).antonyms()).containsExactly("unreason");
    }

    @Test
    void parsesOxfordEntryWithCollocationsAndIdioms() {
        String html = """
                <html><body>
                <div id="entryContent"><div class="entry">
                  <div class="top-container">
                    <h1 class="headword">reason</h1>
                    <span class="pos">noun</span>
                    <div class="phons_br"><div class="sound pron-uk" data-src-mp3="https://ox/uk.mp3"></div><span class="phon">/ˈriːzn/</span></div>
                  </div>
                  <ol class="senses_multiple">
                    <li class="sense" cefr="a1">
                      <span class="grammar">[countable]</span>
                      <span class="def">a cause or an explanation for something</span>
                      <ul class="examples"><li><span class="x">He did not give a reason.</span></li></ul>
                      <span unbox="synonyms"><span class="body"><span class="unbox">explanation ▪ grounds ▪ motive</span></span></span>
                      <span unbox="opposites"><span class="body"><span class="unbox">unreason</span></span></span>
                      <div class="collapse"><span class="unbox" unbox="snippet"><ul class="collocs_list"><li>good reason</li></ul></span></div>
                    </li>
                  </ol>
                  <div class="idioms">
                    <span class="idm-g">
                      <span class="idm">it stands to reason</span>
                      <ol class="sense_single"><li class="sense"><span class="def">it must be clear</span><ul class="examples"><li><span class="x">It stands to reason.</span></li></ul></li></ol>
                    </span>
                  </div>
                </div></div>
                </body></html>
                """;
        Document doc = Jsoup.parse(html);
        Optional<SourceEntry> parsed = parser.parseOxford(doc, "reason");

        assertThat(parsed).isPresent();
        SourceEntry e = parsed.get();
        assertThat(e.senses).hasSize(1);
        assertThat(e.senses.get(0).cefrLevel()).isEqualTo("A1");
        assertThat(e.senses.get(0).examples()).containsExactly("He did not give a reason.");
        assertThat(e.collocations).contains("good reason");
        assertThat(e.senses.get(0).synonyms()).containsExactly("explanation", "grounds", "motive");
        assertThat(e.senses.get(0).antonyms()).containsExactly("unreason");
        assertThat(e.idioms).hasSize(1);
        assertThat(e.idioms.get(0).phrase()).isEqualTo("it stands to reason");
    }

    @Test
    void takesOppositeOfHeadwordFromOxfordWordFamily() {
        String html = """
                <html><body>
                <div id="entryContent"><div class="entry">
                  <div class="top-container">
                    <h1 class="headword">happy</h1>
                    <span class="pos">adjective</span>
                  </div>
                  <span unbox="wordfamily"><span class="body"><ul class="ul">
                    <li class="li"><span class="p"><span class="wfw">happy</span>
                      <span class="wfp">adjective</span> <span class="wfo">(≠ unhappy)</span></span></li>
                    <li class="li"><span class="p"><span class="wfw">happily</span>
                      <span class="wfp">adverb</span> <span class="wfo">(≠ unhappily)</span></span></li>
                  </ul></span></span>
                  <ol class="senses_multiple">
                    <li class="sense"><span class="def">feeling pleasure</span></li>
                  </ol>
                </div></div>
                </body></html>
                """;

        Optional<SourceEntry> parsed = parser.parseOxford(Jsoup.parse(html), "happy");

        assertThat(parsed).isPresent();
        assertThat(parsed.get().senses.get(0).antonyms()).containsExactly("unhappy");
    }
}
