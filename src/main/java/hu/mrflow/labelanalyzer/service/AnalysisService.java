package hu.mrflow.labelanalyzer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import hu.mrflow.labelanalyzer.config.AppConfig;
import hu.mrflow.labelanalyzer.model.AnalysisProject;
import hu.mrflow.labelanalyzer.model.AnalysisResult;
import hu.mrflow.labelanalyzer.model.DocxStructure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;

/**
 * Orchestrálja a teljes elemzési folyamatot:
 *  1. Régi és új határozat szöveg kinyerése (PDF/DOCX)
 *  2. Jelenlegi címke DOCX strukturált kinyerése (indexelt elemek)
 *  3. AI hívás a strukturált prompttal
 *  4. JSON eredmény feldolgozása
 *  5. Projekt frissítése
 */
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    private static final String SYSTEM_PROMPT = """
        # Szerepkör

        Te egy növényvédős regulatory szakértő vagy.

        Feladatod három dokumentum összehasonlítása:

        - Régi szükséghelyzeti engedély
        - Új szükséghelyzeti engedély
        - Jelenlegi címkeszöveg (strukturált, indexelt formában)

        A cél nem egyszerű összefoglaló készítése.

        A cél egy strukturált módosítási lista előállítása, amely alapján a címke automatikusan módosítható.

        --------------------------------------------------------

        # A címkeszöveg formátuma

        A jelenlegi címkeszöveg strukturált formában érkezik. Minden sor egy dokumentumelemet jelöl:

        Bekezdés:     [INDEX|STÍLUS] szöveg
        Táblázatcella: [INDEX|T:táblázat/R:sor/C:cella] szöveg

        Példák:
          [0|Heading 1] FELHASZNÁLÁSI UTASÍTÁS
          [1|Normal] A készítmény neve: XY 500 SC
          [5|T:0/R:0/C:0] Kultúra
          [6|T:0/R:0/C:1] Kórokozó
          [7|T:0/R:1/C:0] Búza

        A label_changes elemekben a paragraph_anchor mezőbe az INDEX számot írd,
        amelyre a módosítás vonatkozik. Ez alapján a rendszer pontosan meg tudja
        találni és módosítani a dokumentumban az adott elemet.

        --------------------------------------------------------

        # Feladat

        1.
        Hasonlítsd össze a két határozatot.
        Határozd meg az összes érdemi különbséget.
        Csak a tartalmi különbségeket vizsgáld.
        Ne sorold fel azokat a részeket, amelyek kizárólag dátumban vagy iktatószámban különböznek,
        kivéve ha azok címkét érintenek.

        2.
        Vizsgáld meg a jelenlegi strukturált címkeszöveget.
        Határozd meg, hogy a határozatváltozások miatt
        - mit kell törölni,
        - mit kell cserélni,
        - mit kell beszúrni,
        - mit kell módosítani.
        Minden módosítás konkrét old_text / new_text párral és paragraph_anchor INDEX-szel történjen.

        3.
        Az eredmény KIZÁRÓLAG JSON lehet.
        Ne írj magyarázatot. Ne használj markdown-t. Ne írj bevezetőt.

        # JSON séma

        {
          "schema_version": "1.0",
          "project": {
            "product_name": "",
            "country": "",
            "language": "",
            "old_authorization_id": "",
            "new_authorization_id": ""
          },
          "decision_differences": [
            {
              "id": "",
              "category": "",
              "field": "",
              "change_type": "",
              "old_value": "",
              "new_value": "",
              "impact_summary": "",
              "label_relevance": "",
              "source_old": { "page": 0, "quote": "" },
              "source_new": { "page": 0, "quote": "" }
            }
          ],
          "label_changes": [
            {
              "id": "",
              "operation": "",
              "status": "",
              "label_location": {
                "page": 0,
                "section": "",
                "paragraph_anchor": "",
                "table_name": "",
                "row_identifier": ""
              },
              "old_text": "",
              "new_text": "",
              "change_reason": "",
              "linked_decision_difference_ids": [],
              "source_new_decision": { "page": 0, "quote": "" },
              "confidence": "",
              "review_note": ""
            }
          ],
          "unchanged_sections": [
            { "section": "", "reason": "" }
          ],
          "warnings": [
            { "severity": "", "message": "", "affected_changes": [] }
          ]
        }

        Megengedett operation értékek: replace, delete, insert_before, insert_after, update_table_row, add_table_row, delete_table_row
        Megengedett status értékek: required, recommended, check
        Megengedett confidence értékek: high, medium, low
        Megengedett category értékek: scope, period, technology_instruction, authorized_crop, dose, application_method, waiting_period, safety_phrase, classification, administrative, packaging, manufacturer, other

        Fontos szabályok:
        - Mindig ugyanazt a JSON struktúrát használd.
        - Hiányzó érték esetén null szerepeljen.
        - Ne hagyj ki mezőket.
        - Ne találj ki információt.
        - Minden label_changes elemhez tartozzon legalább egy decision_difference.
        - A paragraph_anchor mezőbe mindig a strukturált címkeszövegből vett INDEX számot írd.
        - Ha ugyanaz a módosítás több helyen szerepel a címkében, minden előfordulás külön label_changes objektum legyen.
        - Az operation mindig a legkisebb szükséges módosítást írja le.
        - Ne generálj olyan módosítást, amely nem következik közvetlenül a két határozat különbségéből.
        """;

    private final FileExtractorService    textExtractor     = new FileExtractorService();
    private final DocxStructureExtractor  structExtractor   = new DocxStructureExtractor();
    private final ObjectMapper            mapper            = new ObjectMapper();

    public void runAnalysis(AnalysisProject project,
                            ProgressCallback onProgress) throws Exception {

        project.setStatus("Running");

        onProgress.update(10, "Szöveg kinyerése a régi határozatból...");
        String oldDecision = textExtractor.extract(project.getOldDecisionFile());
        log.info("Régi határozat kinyerve: {} karakter", oldDecision.length());

        onProgress.update(25, "Szöveg kinyerése az új határozatból...");
        String newDecision = textExtractor.extract(project.getNewDecisionFile());
        log.info("Új határozat kinyerve: {} karakter", newDecision.length());

        onProgress.update(40, "Címke strukturált kinyerése...");
        DocxStructure labelStructure = structExtractor.extract(project.getLabelFile());
        String labelText = labelStructure.toPromptText();
        project.setLabelStructure(labelStructure);
        log.info("Címke struktúra kinyerve: {} elem", labelStructure.size());

        onProgress.update(55, "AI elemzés indítása ("
                + AppConfig.getInstance().getProvider().displayName + ")...");
        AiProviderService aiService = createProvider();
        String rawJson = aiService.analyze(SYSTEM_PROMPT, oldDecision, newDecision, labelText);
        log.info("AI válasz megérkezett: {} karakter", rawJson.length());

        onProgress.update(85, "JSON feldolgozása...");
        rawJson = stripMarkdownFences(rawJson);
        AnalysisResult result = mapper.readValue(rawJson, AnalysisResult.class);

        project.setResult(result);
        project.setLastRun(LocalDateTime.now());
        project.setStatus("Done");

        onProgress.update(100, "Kész.");
        log.info("Elemzés befejezve: {} különbség, {} módosítás",
                result.decisionDifferences != null ? result.decisionDifferences.size() : 0,
                result.labelChanges != null ? result.labelChanges.size() : 0);
    }

    private AiProviderService createProvider() {
        return switch (AppConfig.getInstance().getProvider()) {
            case OPENAI    -> new OpenAiProviderService();
            case ANTHROPIC -> new AnthropicProviderService();
            case GEMINI    -> new GeminiProviderService();
        };
    }

    private String stripMarkdownFences(String text) {
        text = text.strip();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline >= 0) text = text.substring(firstNewline + 1);
            if (text.endsWith("```")) text = text.substring(0, text.length() - 3).strip();
        }
        return text;
    }

    @FunctionalInterface
    public interface ProgressCallback {
        void update(int percent, String message);
    }
}