package hu.mrflow.labelanalyzer.model;

import java.io.File;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Egy DOCX dokumentum teljes strukturált tartalma.
 * Az elemek listája sorrendben tartalmazza a dokumentum összes
 * bekezdését, táblázatcelláját és képét, globális indexszel ellátva.
 */
public class DocxStructure {

    public final File sourceFile;
    public final List<DocxElement> elements;

    public DocxStructure(File sourceFile, List<DocxElement> elements) {
        this.sourceFile = sourceFile;
        this.elements   = elements;
    }

    /**
     * Az AI prompthoz használható formázott szöveg.
     * Minden sor tartalmaz egy indexelt elemet.
     *
     * Példa:
     *   [0|Heading 1] FELHASZNÁLÁSI UTASÍTÁS
     *   [1|Normal] A készítmény neve: XY 500 SC
     *   [2|T:0/R:0/C:0] Kultúra
     *   [3|T:0/R:0/C:1] Kórokozó
     *   [4|T:0/R:1/C:0] Búza
     *   ...
     */
    public String toPromptText() {
        return elements.stream()
                .filter(e -> e.text != null && !e.text.isBlank())
                .map(DocxElement::toPromptLine)
                .collect(Collectors.joining("\n"));
    }

    /**
     * Egy elemet keres index alapján.
     */
    public DocxElement findByIndex(int index) {
        return elements.stream()
                .filter(e -> e.index == index)
                .findFirst()
                .orElse(null);
    }

    /**
     * Szöveg alapján keresi a legjobban egyező elemet (fuzzy match).
     * Akkor hasznos ha az AI nem pontosan az index alapján hivatkozik.
     */
    public DocxElement findByText(String text) {
        if (text == null || text.isBlank()) return null;
        String needle = text.trim().toLowerCase();
        // Pontos egyezés
        return elements.stream()
                .filter(e -> e.text != null && e.text.trim().toLowerCase().contains(needle))
                .findFirst()
                .orElse(null);
    }

    public int size() { return elements.size(); }
}