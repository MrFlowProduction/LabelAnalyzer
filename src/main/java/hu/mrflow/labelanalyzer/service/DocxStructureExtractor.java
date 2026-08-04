package hu.mrflow.labelanalyzer.service;

import hu.mrflow.labelanalyzer.model.DocxElement;
import hu.mrflow.labelanalyzer.model.DocxStructure;
import org.apache.poi.xwpf.usermodel.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * DOCX dokumentum strukturált kinyerése.
 *
 * Az Apache POI XWPFDocument elemeit sorrendben dolgozza fel:
 *  - Bekezdések (XWPFParagraph) → DocxElement.PARAGRAPH
 *  - Táblázatok (XWPFTable) → DocxElement.TABLE_CELL soronként/cellanként
 *  - Képek → DocxElement.IMAGE jelző
 *
 * A kinyert struktúra két célra szolgál:
 *  1. AI prompthoz: indexelt szöveg ahol az AI hivatkozhat az elemek sorszámára
 *  2. Visszaíráshoz: az index alapján megtalálható a POI objektum a módosításhoz
 */
public class DocxStructureExtractor {

    private static final Logger log = LoggerFactory.getLogger(DocxStructureExtractor.class);

    public DocxStructure extract(File file) throws Exception {
        log.info("DOCX struktúra kinyerése: {}", file.getName());

        List<DocxElement> elements = new ArrayList<>();
        int index = 0;

        try (FileInputStream fis = new FileInputStream(file);
             XWPFDocument doc = new XWPFDocument(fis)) {

            // A dokumentum body elemeit sorrendben dolgozzuk fel
            // IBodyElement lehet: paragraph, table, sdt (content control)
            for (IBodyElement bodyElement : doc.getBodyElements()) {

                if (bodyElement instanceof XWPFParagraph para) {
                    // ── Bekezdés ──────────────────────────────────────────────
                    String text = para.getText();
                    String style = getStyleName(para);

                    // Kép ellenőrzés: ha a bekezdés képet tartalmaz
                    if (containsImage(para)) {
                        elements.add(DocxElement.image(index++));
                        log.debug("[{}|Image]", index - 1);
                        continue;
                    }

                    // Üres bekezdés: megtartjuk de nem küldjük az AI-nak
                    // (az index mégis nő, hogy a visszaíráshoz pontos legyen)
                    elements.add(new DocxElement(index++, style, text));
                    if (!text.isBlank()) {
                        log.debug("[{}|{}] {}", index - 1, style,
                                text.length() > 60 ? text.substring(0, 60) + "…" : text);
                    }

                } else if (bodyElement instanceof XWPFTable table) {
                    // ── Táblázat ──────────────────────────────────────────────
                    int tableIdx = getTableIndex(doc, table);
                    log.debug("Táblázat #{}, {} sor", tableIdx, table.getRows().size());

                    for (int r = 0; r < table.getRows().size(); r++) {
                        XWPFTableRow row = table.getRow(r);
                        for (int c = 0; c < row.getTableCells().size(); c++) {
                            XWPFTableCell cell = row.getCell(c);
                            String cellText = extractCellText(cell);
                            elements.add(new DocxElement(index++, tableIdx, r, c, cellText));
                            log.debug("[{}|T:{}/R:{}/C:{}] {}", index - 1, tableIdx, r, c,
                                    cellText.length() > 40 ? cellText.substring(0, 40) + "…" : cellText);
                        }
                    }
                }
            }
        }

        log.info("Kinyerve {} elem: {}", elements.size(), file.getName());
        return new DocxStructure(file, elements);
    }

    // ── Segéd metódusok ───────────────────────────────────────────────────────

    private String getStyleName(XWPFParagraph para) {
        String styleId = para.getStyleID();
        if (styleId == null) return "Normal";
        // Rövid nevek: a Word belső stílusneveit használjuk
        return switch (styleId) {
            case "Heading1", "1"  -> "Heading 1";
            case "Heading2", "2"  -> "Heading 2";
            case "Heading3", "3"  -> "Heading 3";
            case "ListParagraph"  -> "List";
            case "TableParagraph" -> "TablePara";
            default               -> styleId;
        };
    }

    private boolean containsImage(XWPFParagraph para) {
        for (XWPFRun run : para.getRuns()) {
            if (!run.getEmbeddedPictures().isEmpty()) return true;
        }
        return false;
    }

    /**
     * Táblázat cella teljes szövegének kinyerése (több bekezdés összefűzve).
     */
    private String extractCellText(XWPFTableCell cell) {
        StringBuilder sb = new StringBuilder();
        for (XWPFParagraph para : cell.getParagraphs()) {
            String t = para.getText();
            if (!t.isBlank()) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(t.trim());
            }
        }
        return sb.toString();
    }

    /**
     * A táblázat sorszámát határozza meg a dokumentumon belül.
     */
    private int getTableIndex(XWPFDocument doc, XWPFTable target) {
        int idx = 0;
        for (XWPFTable t : doc.getTables()) {
            if (t == target) return idx;
            idx++;
        }
        return idx;
    }
}