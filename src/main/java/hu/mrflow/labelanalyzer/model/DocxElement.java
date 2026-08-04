package hu.mrflow.labelanalyzer.model;

/**
 * Egy DOCX strukturális elem – bekezdés, táblázatcella, vagy kép.
 *
 * Az AI ezt kapja bemenetként indexelt formában, és a label_changes
 * location mezőiben ezekre az indexekre hivatkozik vissza.
 */
public class DocxElement {

    public enum Type {
        PARAGRAPH,   // sima bekezdés
        TABLE_CELL,  // táblázat cella
        IMAGE        // kép (szöveg nélkül, csak jelzés)
    }

    // ── Azonosítók ────────────────────────────────────────────────────────────

    /** Globális sorszám a dokumentumban (0-tól) */
    public final int index;

    /** Elem típusa */
    public final Type type;

    // ── Bekezdés mezők ────────────────────────────────────────────────────────

    /** Word stílus neve (pl. "Heading 1", "Normal", "List Paragraph") */
    public final String style;

    /** Szöveg tartalom */
    public final String text;

    // ── Táblázat mezők (csak TABLE_CELL esetén) ───────────────────────────────

    /** Táblázat sorszáma a dokumentumban (0-tól) */
    public final int tableIndex;

    /** Sor sorszáma a táblázaton belül (0-tól) */
    public final int rowIndex;

    /** Cella sorszáma a soron belül (0-tól) */
    public final int cellIndex;

    // ── Konstruktorok ─────────────────────────────────────────────────────────

    /** Bekezdés elem */
    public DocxElement(int index, String style, String text) {
        this.index      = index;
        this.type       = Type.PARAGRAPH;
        this.style      = style;
        this.text       = text;
        this.tableIndex = -1;
        this.rowIndex   = -1;
        this.cellIndex  = -1;
    }

    /** Táblázatcella elem */
    public DocxElement(int index, int tableIndex, int rowIndex, int cellIndex, String text) {
        this.index      = index;
        this.type       = Type.TABLE_CELL;
        this.style      = "TableCell";
        this.text       = text;
        this.tableIndex = tableIndex;
        this.rowIndex   = rowIndex;
        this.cellIndex  = cellIndex;
    }

    /** Kép jelző elem */
    public static DocxElement image(int index) {
        return new DocxElement(index, "Image", "[KÉP]");
    }

    // ── Szöveg reprezentáció az AI számára ────────────────────────────────────

    /**
     * Az AI promptban megjelenő sor formátuma:
     *   [42|Normal] Ez a bekezdés szövege
     *   [43|T:0/R:1/C:0] Táblázat cella tartalma
     */
    public String toPromptLine() {
        if (type == Type.TABLE_CELL) {
            return String.format("[%d|T:%d/R:%d/C:%d] %s",
                    index, tableIndex, rowIndex, cellIndex, text);
        }
        return String.format("[%d|%s] %s", index, style, text);
    }

    @Override
    public String toString() {
        return toPromptLine();
    }
}