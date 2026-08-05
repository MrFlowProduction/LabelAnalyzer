package hu.mrflow.labelanalyzer.service;

import hu.mrflow.labelanalyzer.model.AnalysisResult;
import hu.mrflow.labelanalyzer.model.DocxElement;
import hu.mrflow.labelanalyzer.model.DocxStructure;
import org.apache.poi.xwpf.usermodel.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A label_changes listában szereplő módosításokat alkalmazza a DOCX fájlra.
 *
 * Szövegegyezés stratégia (szigorútól lazáig):
 *  1. Pontos egyezés
 *  2. Normalizált egyezés (whitespace normalizálás)
 *  3. Kulcsszó alapú egyezés (az old_text első és utolsó 30 karaktere)
 */
public class DocxPatchService {

    private static final Logger log = LoggerFactory.getLogger(DocxPatchService.class);

    /** A módosított szövegrészek kiemelésének színe a kimeneti DOCX-ban. */
    private static final String HIGHLIGHT_COLOR = "yellow";

    public record PatchResult(
            int applied,
            int alreadyApplied,
            int skipped,
            int failed,
            List<String> messages,
            File outputFile
    ) {}

    public PatchResult apply(DocxStructure structure,
                             List<AnalysisResult.LabelChange> changes,
                             File outputFile) throws Exception {

        if (changes == null || changes.isEmpty()) {
            return new PatchResult(0, 0, 0, 0, List.of("Nincs elvégzendő módosítás."), null);
        }

        File sourceFile = structure.sourceFile;
        File backup = createBackup(sourceFile);
        log.info("Biztonsági másolat: {}", backup.getName());

        File target = outputFile != null ? outputFile : sourceFile;

        int applied = 0, alreadyApplied = 0, skipped = 0, failed = 0;
        java.util.List<String> messages = new java.util.ArrayList<>();

        try (FileInputStream fis = new FileInputStream(sourceFile);
             XWPFDocument doc = new XWPFDocument(fis)) {

            for (AnalysisResult.LabelChange change : changes) {
                try {
                    if (change.oldText != null && change.oldText.equals(change.newText)) {
                        // Az AI old_text/new_text mezője szó szerint azonos – nincs tényleges
                        // eltérés (pl. a címke már korábban frissült). Nincs mit kiemelni,
                        // ezért ne is nyúljunk a bekezdéshez.
                        alreadyApplied++;
                        messages.add(String.format("ℹ [%s] Már alkalmazva (nincs tényleges eltérés): %s",
                                change.id, truncate(change.oldText, 60)));
                        log.info("[{}] Már alkalmazva (old_text == new_text, nincs eltérés)", change.id);
                        continue;
                    }

                    boolean ok = applyChange(doc, structure, change);
                    if (ok) {
                        applied++;
                        messages.add(String.format("✔ [%s] %s", change.id, change.operation));
                        log.info("[{}] {} → OK", change.id, change.operation);
                    } else if (change.newText != null && !change.newText.isBlank()
                            && isTextPresent(doc, change.newText)) {
                        // A cél szöveg már szerepel a dokumentumban – korábbi futtatásból,
                        // vagy mert a cím már eleve tartalmazza. Ez nem hiba, csak nincs mit tenni.
                        alreadyApplied++;
                        messages.add(String.format("ℹ [%s] Már alkalmazva: %s",
                                change.id, truncate(change.oldText, 60)));
                        log.info("[{}] Már alkalmazva (a cél szöveg már szerepel a dokumentumban): {}",
                                change.id, truncate(change.oldText, 60));
                    } else {
                        skipped++;
                        messages.add(String.format("⚠ [%s] Nem található: %s",
                                change.id, truncate(change.oldText, 60)));
                        log.warn("[{}] Nem található szöveg: {}", change.id, truncate(change.oldText, 60));
                    }
                } catch (Exception e) {
                    failed++;
                    messages.add(String.format("✖ [%s] HIBA: %s", change.id, e.getMessage()));
                    log.error("[{}] Hiba", change.id, e);
                }
            }

            try (FileOutputStream fos = new FileOutputStream(target)) {
                doc.write(fos);
            }
            log.info("Mentve: {} ({} OK, {} már alkalmazva, {} kihagyva, {} hiba)",
                    target.getName(), applied, alreadyApplied, skipped, failed);
        }

        return new PatchResult(applied, alreadyApplied, skipped, failed, messages, target);
    }

    /**
     * Megvizsgálja, hogy egy szöveg (jellemzően a change.newText) már szerepel-e
     * valahol a dokumentumban – bekezdésben, egyetlen táblázatcellás bekezdésben,
     * vagy egy cella több bekezdését átfogva. Ha igen, a hozzá tartozó módosítás
     * feltehetően egy korábbi futtatásban már alkalmazásra került.
     */
    private boolean isTextPresent(XWPFDocument doc, String text) {
        for (XWPFParagraph para : doc.getParagraphs()) {
            if (matchesFuzzy(para.getText(), text)) return true;
        }
        for (XWPFTable table : doc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph para : cell.getParagraphs()) {
                        if (matchesFuzzy(para.getText(), text)) return true;
                    }
                    if (matchesFuzzy(cellCombinedText(cell), text)) return true;
                }
            }
        }
        return false;
    }

    // ── Műveletek ─────────────────────────────────────────────────────────────

    private boolean applyChange(XWPFDocument doc, DocxStructure structure,
                                AnalysisResult.LabelChange change) {
        return switch (change.operation != null ? change.operation : "") {
            case "replace"          -> doReplace(doc, structure, change);
            case "delete"           -> doDelete(doc, structure, change);
            case "insert_before"    -> doInsert(doc, structure, change, false);
            case "insert_after"     -> doInsert(doc, structure, change, true);
            case "update_table_row" -> doUpdateTableCell(doc, structure, change);
            case "add_table_row"    -> doAddTableRow(doc, structure, change);
            case "delete_table_row" -> doDeleteTableRow(doc, structure, change);
            default -> { log.warn("Ismeretlen operation: {}", change.operation); yield false; }
        };
    }

    private boolean doReplace(XWPFDocument doc, DocxStructure structure,
                              AnalysisResult.LabelChange change) {
        if (change.oldText == null || change.oldText.isBlank() || change.newText == null) return false;

        // 1. Index alapján keresés
        DocxElement target = findElement(structure, change);
        if (target != null) {
            boolean ok = replaceInElement(doc, target, change.oldText, change.newText);
            if (ok) return true;
            log.debug("[{}] Index alapú csere sikertelen, fallback szöveges keresésre", change.id);
        }

        // 2. Teljes dokumentum keresés
        return replaceInDocument(doc, change.oldText, change.newText);
    }

    private boolean doDelete(XWPFDocument doc, DocxStructure structure,
                             AnalysisResult.LabelChange change) {
        String searchText = change.oldText != null && !change.oldText.isBlank() ? change.oldText : change.newText;
        if (searchText == null || searchText.isBlank()) return false;
        return replaceInDocument(doc, searchText, "");
    }

    private boolean doInsert(XWPFDocument doc, DocxStructure structure,
                             AnalysisResult.LabelChange change, boolean after) {
        if (change.newText == null) return false;
        DocxElement ref = findElement(structure, change);
        String refText = ref != null ? ref.text : null;
        XWPFParagraph existing = refText != null ? findParagraphFuzzy(doc, refText) : null;

        if (existing == null) {
            XWPFParagraph para = doc.createParagraph();
            XWPFRun run = para.createRun();
            run.setText(change.newText);
            highlightRun(run);
            log.warn("[{}] Insert: referencia nem található, dokumentum végére szúrva", change.id);
            return true;
        }

        // A meglévő szöveget változatlanul, az újonnan beszúrt részt kiemelve írjuk vissza,
        // hogy a beszúrás jól láthatóan elkülönüljön a felülvizsgálatnál.
        String currentText = existing.getText();
        clearParagraph(existing);
        if (after) {
            existing.createRun().setText(currentText + "\n");
            XWPFRun inserted = existing.createRun();
            inserted.setText(change.newText);
            highlightRun(inserted);
        } else {
            XWPFRun inserted = existing.createRun();
            inserted.setText(change.newText);
            highlightRun(inserted);
            existing.createRun().setText("\n" + currentText);
        }
        return true;
    }

    private boolean doUpdateTableCell(XWPFDocument doc, DocxStructure structure,
                                      AnalysisResult.LabelChange change) {
        if (change.oldText == null || change.oldText.isBlank() || change.newText == null) return false;
        DocxElement el = findElement(structure, change);
        if (el != null && el.type == DocxElement.Type.TABLE_CELL) {
            return updateTableCell(doc, el.tableIndex, el.rowIndex, el.cellIndex,
                    change.oldText, change.newText);
        }
        return replaceInAllCells(doc, change.oldText, change.newText);
    }

    private boolean doAddTableRow(XWPFDocument doc, DocxStructure structure,
                                  AnalysisResult.LabelChange change) {
        if (change.newText == null) return false;
        int tableIdx = getTableIndexFromChange(change);
        if (tableIdx >= doc.getTables().size()) tableIdx = 0;
        XWPFTable table = doc.getTables().get(tableIdx);
        XWPFTableRow newRow = table.createRow();
        String[] cellTexts = change.newText.split("\\|");
        for (int i = 0; i < Math.min(cellTexts.length, newRow.getTableCells().size()); i++) {
            XWPFTableCell cell = newRow.getCell(i);
            if (cell == null) cell = newRow.createCell();
            cell.setText(cellTexts[i].trim());
            highlightCell(cell);
        }
        return true;
    }

    private void highlightCell(XWPFTableCell cell) {
        for (XWPFParagraph para : cell.getParagraphs()) {
            for (XWPFRun run : para.getRuns()) {
                highlightRun(run);
            }
        }
    }

    private boolean doDeleteTableRow(XWPFDocument doc, DocxStructure structure,
                                     AnalysisResult.LabelChange change) {
        String searchText = change.oldText;
        if (searchText == null) return false;
        for (XWPFTable table : doc.getTables()) {
            for (int r = 0; r < table.getRows().size(); r++) {
                String rowText = table.getRow(r).getTableCells().stream()
                        .map(XWPFTableCell::getText).reduce("", (a, b) -> a + " " + b).trim();
                if (normalizeWs(rowText).contains(normalizeWs(searchText))) {
                    table.removeRow(r);
                    return true;
                }
            }
        }
        return false;
    }

    // ── Szöveg keresés és csere ───────────────────────────────────────────────

    /**
     * Szöveg cseréje egy dokumentumelemben.
     * Először normalizált összehasonlítással keres, majd az eredeti
     * run-struktúrán belül végzi el a cserét.
     */
    private boolean replaceInElement(XWPFDocument doc, DocxElement element,
                                     String oldText, String newText) {
        if (element.type == DocxElement.Type.TABLE_CELL) {
            return updateTableCell(doc, element.tableIndex,
                    element.rowIndex, element.cellIndex, oldText, newText);
        }
        XWPFParagraph para = findParagraphFuzzy(doc, element.text);
        if (para == null) return false;
        return replaceParagraphText(para, oldText, newText);
    }

    /**
     * Csere az egész dokumentumban – bekezdések + táblázatok.
     */
    private boolean replaceInDocument(XWPFDocument doc, String oldText, String newText) {
        boolean found = false;

        // Bekezdések
        for (XWPFParagraph para : doc.getParagraphs()) {
            if (matchesFuzzy(para.getText(), oldText) && replaceParagraphText(para, oldText, newText)) {
                found = true;
            }
        }

        // Táblázatok
        if (!found) {
            found = replaceInAllCells(doc, oldText, newText);
        }

        return found;
    }

    private boolean replaceInAllCells(XWPFDocument doc, String oldText, String newText) {
        boolean found = false;
        for (XWPFTable table : doc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    boolean replacedHere = false;
                    for (XWPFParagraph para : cell.getParagraphs()) {
                        if (matchesFuzzy(para.getText(), oldText) && replaceParagraphText(para, oldText, newText)) {
                            replacedHere = true;
                        }
                    }
                    if (!replacedHere && matchesFuzzy(cellCombinedText(cell), oldText)) {
                        replacedHere = replaceAcrossCellParagraphs(cell, oldText, newText);
                    }
                    found = found || replacedHere;
                }
            }
        }
        return found;
    }

    /**
     * Bekezdés szövegcseréje.
     *
     * Stratégia:
     * 1. Pontos csere a run-ok összefűzött szövegén
     * 2. Normalizált csere (whitespace-toleráns)
     * 3. Részleges csere (ha az oldText egy részét tartalmazza)
     *
     * A formázás megőrzése érdekében az első run-ba írjuk az új szöveget
     * és a többit töröljük – ez az egyetlen megbízható módszer POI-ban.
     */
    private boolean replaceParagraphText(XWPFParagraph para, String oldText, String newText) {
        // Üres/blank oldText-re a String.replace("", ...) minden karakter közé beszúrná
        // az új szöveget – ezt mindenképp el kell kerülni.
        if (oldText == null || oldText.isBlank()) return false;

        String current = para.getText();

        // 1. Pontos egyezés
        if (current.contains(oldText)) {
            String updated = current.replace(oldText, newText);
            overwriteParagraphWithDiff(para, current, updated);
            log.debug("Pontos csere: '{}'", truncate(oldText, 40));
            return true;
        }

        // 2. Normalizált egyezés – tabulátorok, többszörös szóközök normalizálása
        String normalCurrent = normalizeWs(current);
        String normalOld     = normalizeWs(oldText);
        if (normalCurrent.contains(normalOld)) {
            // A new_text-et is normalizáljuk ha kell
            String updated = normalCurrent.replace(normalOld, normalizeWs(newText));
            overwriteParagraphWithDiff(para, normalCurrent, updated);
            log.debug("Normalizált csere: '{}'", truncate(oldText, 40));
            return true;
        }

        // 3. Kulcsszó alapú egyezés – az oldText elejét és végét keressük
        if (matchesKeywords(normalCurrent, normalOld)) {
            // Ha a kulcsszavak egyeznek, a teljes bekezdést cseréljük new_text-re
            overwriteParagraphWithDiff(para, current, newText);
            log.debug("Kulcsszó alapú csere: '{}'", truncate(oldText, 40));
            return true;
        }

        return false;
    }

    /**
     * Bekezdés tartalmának felülírása úgy, hogy az eredeti (beforeText) és az új
     * (afterText) szöveg közötti szó-szintű különbség alapján CSAK a ténylegesen
     * új/módosult szavak kapnak kiemelést – a változatlanul megmaradó rész nem.
     */
    private void overwriteParagraphWithDiff(XWPFParagraph para, String beforeText, String afterText) {
        clearParagraph(para);
        List<String> newTokens = tokenize(afterText);
        if (newTokens.isEmpty()) return;

        boolean[] changed = diffChangedMask(tokenize(beforeText), newTokens);

        StringBuilder buf = new StringBuilder();
        boolean bufHighlighted = changed[0];
        for (int i = 0; i < newTokens.size(); i++) {
            if (changed[i] != bufHighlighted) {
                appendRun(para, buf.toString(), bufHighlighted);
                buf.setLength(0);
                bufHighlighted = changed[i];
            }
            buf.append(newTokens.get(i));
        }
        appendRun(para, buf.toString(), bufHighlighted);
    }

    private void appendRun(XWPFParagraph para, String text, boolean highlight) {
        XWPFRun run = para.createRun();
        run.setText(text);
        if (highlight) highlightRun(run);
    }

    /** Szöveg felbontása szavakra és köztes whitespace-blokkokra, ebben a sorrendben. */
    private List<String> tokenize(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<String> tokens = new ArrayList<>();
        Matcher m = Pattern.compile("\\s+|\\S+").matcher(text);
        while (m.find()) tokens.add(m.group());
        return tokens;
    }

    /**
     * LCS (leghosszabb közös részsorozat) alapú szódiff: a visszaadott tömb
     * i. eleme akkor true, ha newTokens.get(i) NEM része az oldTokens-szel közös
     * részsorozatnak – vagyis ténylegesen új vagy módosult szó/token.
     */
    private boolean[] diffChangedMask(List<String> oldTokens, List<String> newTokens) {
        int n = oldTokens.size(), m = newTokens.size();
        boolean[] changed = new boolean[m];
        if (m == 0) return changed;
        if (n == 0) {
            Arrays.fill(changed, true);
            return changed;
        }

        int[][] lcs = new int[n + 1][m + 1];
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                lcs[i][j] = oldTokens.get(i - 1).equals(newTokens.get(j - 1))
                        ? lcs[i - 1][j - 1] + 1
                        : Math.max(lcs[i - 1][j], lcs[i][j - 1]);
            }
        }

        boolean[] isCommon = new boolean[m];
        int i = n, j = m;
        while (i > 0 && j > 0) {
            if (oldTokens.get(i - 1).equals(newTokens.get(j - 1))) {
                isCommon[j - 1] = true;
                i--; j--;
            } else if (lcs[i - 1][j] >= lcs[i][j - 1]) {
                i--;
            } else {
                j--;
            }
        }

        for (int k = 0; k < m; k++) {
            changed[k] = !isCommon[k];
        }
        return changed;
    }

    private void clearParagraph(XWPFParagraph para) {
        for (int i = para.getRuns().size() - 1; i >= 0; i--) {
            para.removeRun(i);
        }
    }

    /** A patch által módosított run kiemelése, hogy a felülvizsgálatnál jól látszódjon. */
    private void highlightRun(XWPFRun run) {
        run.setTextHighlightColor(HIGHLIGHT_COLOR);
    }

    // ── Fuzzy keresés ─────────────────────────────────────────────────────────

    /**
     * Pontos vagy normalizált egyezés ellenőrzése.
     */
    private boolean matchesFuzzy(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isBlank()) return false;
        if (haystack.contains(needle)) return true;
        return normalizeWs(haystack).contains(normalizeWs(needle));
    }

    /**
     * Kulcsszó alapú egyezés:
     * Az oldText első 40 és utolsó 40 karakterét keresi (normalizálva).
     * Hosszú szövegblokkokhoz hasznos ahol a whitespace különbség nagy.
     */
    private boolean matchesKeywords(String normalHaystack, String normalNeedle) {
        if (normalNeedle.length() < 20) return false;
        String start = normalNeedle.substring(0, Math.min(40, normalNeedle.length())).trim();
        String end   = normalNeedle.substring(Math.max(0, normalNeedle.length() - 40)).trim();
        return normalHaystack.contains(start) && normalHaystack.contains(end);
    }

    /**
     * Whitespace normalizálás:
     * - tabulátorok → szóköz
     * - többszörös szóközök → egy szóköz
     * - sortörések → szóköz
     * - nem törő szóköz → szóköz
     */
    private String normalizeWs(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\t\\r\\n\\u00A0]+", " ")
                .replaceAll(" {2,}", " ")
                .trim();
    }

    // ── Táblázat műveletek ────────────────────────────────────────────────────

    private boolean updateTableCell(XWPFDocument doc, int tableIdx, int rowIdx,
                                    int cellIdx, String oldText, String newText) {
        if (tableIdx < 0 || tableIdx >= doc.getTables().size()) return false;
        XWPFTable table = doc.getTables().get(tableIdx);
        if (rowIdx < 0 || rowIdx >= table.getRows().size()) return false;
        XWPFTableRow row = table.getRow(rowIdx);
        if (cellIdx < 0 || cellIdx >= row.getTableCells().size()) return false;
        XWPFTableCell cell = row.getCell(cellIdx);

        // 1. Csere egyetlen bekezdésen belül
        for (XWPFParagraph para : cell.getParagraphs()) {
            if (matchesFuzzy(para.getText(), oldText) && replaceParagraphText(para, oldText, newText)) {
                return true;
            }
        }

        // 2. A cella több bekezdésből áll (ugyanúgy " | "-lal összefűzve, mint a
        //    DocxStructureExtractor az AI prompthoz) – az old_text a teljes,
        //    összefűzött cellaszöveget tartalmazhatja.
        if (matchesFuzzy(cellCombinedText(cell), oldText)) {
            return replaceAcrossCellParagraphs(cell, oldText, newText);
        }

        return false;
    }

    /**
     * Egy táblázatcella nem üres bekezdéseinek " | "-lal összefűzött szövege –
     * ugyanaz a formátum, amit a DocxStructureExtractor is használ az AI prompthoz.
     */
    private String cellCombinedText(XWPFTableCell cell) {
        return cell.getParagraphs().stream()
                .map(XWPFParagraph::getText)
                .filter(t -> t != null && !t.isBlank())
                .collect(Collectors.joining(" | "));
    }

    /**
     * Csere akkor, amikor az old_text/new_text a cella TÖBB bekezdését fedi le
     * (" | "-lal elválasztva). A new_text szegmenseit a meglévő nem üres
     * bekezdésekhez rendeljük index szerint; ha több szegmens van, mint bekezdés,
     * a maradékot az utolsó bekezdéshez fűzzük.
     */
    private boolean replaceAcrossCellParagraphs(XWPFTableCell cell, String oldText, String newText) {
        List<XWPFParagraph> nonBlank = cell.getParagraphs().stream()
                .filter(p -> p.getText() != null && !p.getText().isBlank())
                .collect(Collectors.toCollection(ArrayList::new));
        if (nonBlank.isEmpty()) return false;

        // A csere előtti szövegeket el kell menteni, mielőtt bármelyik bekezdést
        // felülírnánk – ezekhez képest diffelünk, hogy csak a valódi változás
        // kapjon kiemelést.
        List<String> beforeTexts = nonBlank.stream()
                .map(XWPFParagraph::getText)
                .collect(Collectors.toList());

        String[] segments = newText.split("\\s*\\|\\s*");
        List<String> afterTexts = new ArrayList<>();
        for (int i = 0; i < nonBlank.size(); i++) {
            afterTexts.add(i < segments.length ? segments[i].trim() : "");
        }
        if (segments.length > nonBlank.size()) {
            StringBuilder extra = new StringBuilder(afterTexts.get(afterTexts.size() - 1));
            for (int i = nonBlank.size(); i < segments.length; i++) {
                extra.append(" | ").append(segments[i].trim());
            }
            afterTexts.set(afterTexts.size() - 1, extra.toString());
        }

        for (int i = 0; i < nonBlank.size(); i++) {
            String after = afterTexts.get(i);
            if (after.isBlank()) {
                clearParagraph(nonBlank.get(i));
            } else {
                overwriteParagraphWithDiff(nonBlank.get(i), beforeTexts.get(i), after);
            }
        }

        log.debug("Cellán belüli, több bekezdéses csere: '{}'", truncate(oldText, 40));
        return true;
    }

    // ── Elem keresés ──────────────────────────────────────────────────────────

    private DocxElement findElement(DocxStructure structure, AnalysisResult.LabelChange change) {
        AnalysisResult.LabelLocation loc = change.labelLocation;
        if (loc == null) return null;

        if (loc.paragraphAnchor != null) {
            try {
                int idx = Integer.parseInt(loc.paragraphAnchor);
                DocxElement el = structure.findByIndex(idx);
                if (el != null) return el;
            } catch (NumberFormatException ignored) {}
            return structure.findByText(loc.paragraphAnchor);
        }

        if (change.oldText != null) return structure.findByText(change.oldText);
        return null;
    }

    /**
     * Bekezdést keres normalizált szöveg alapján.
     */
    private XWPFParagraph findParagraphFuzzy(XWPFDocument doc, String text) {
        if (text == null || text.isBlank()) return null;
        String needle = normalizeWs(text);

        // Pontos normalizált egyezés
        for (XWPFParagraph para : doc.getParagraphs()) {
            if (normalizeWs(para.getText()).equals(needle)) return para;
        }

        // Tartalmazás
        for (XWPFParagraph para : doc.getParagraphs()) {
            if (normalizeWs(para.getText()).contains(needle)) return para;
        }

        // Kulcsszó
        for (XWPFParagraph para : doc.getParagraphs()) {
            if (matchesKeywords(normalizeWs(para.getText()), needle)) return para;
        }

        return null;
    }

    // ── Segédek ───────────────────────────────────────────────────────────────

    private int getTableIndexFromChange(AnalysisResult.LabelChange change) {
        try {
            if (change.labelLocation != null && change.labelLocation.tableName != null) {
                return Integer.parseInt(change.labelLocation.tableName);
            }
        } catch (NumberFormatException ignored) {}
        return 0;
    }

    private File createBackup(File original) throws IOException {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        String name = original.getName().replace(".docx", "") + "_backup_" + ts + ".docx";
        File backup = new File(original.getParent(), name);
        Files.copy(original.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return backup;
    }

    private String truncate(String s, int max) {
        if (s == null) return "(null)";
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}