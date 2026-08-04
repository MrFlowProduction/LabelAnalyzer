package hu.mrflow.labelanalyzer.viewmodel;

import hu.mrflow.labelanalyzer.model.AnalysisProject;
import hu.mrflow.labelanalyzer.model.DocxStructure;
import hu.mrflow.labelanalyzer.service.DocxPatchService;
import hu.mrflow.labelanalyzer.service.DocxStructureExtractor;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

/**
 * ViewModel a DOCX módosítás alkalmazásához.
 */
public class PatchViewModel extends BaseViewModel {

    private static final Logger log = LoggerFactory.getLogger(PatchViewModel.class);

    private final BooleanProperty  running       = new SimpleBooleanProperty(false);
    private final BooleanProperty  canPatch      = new SimpleBooleanProperty(false);
    private final StringProperty   statusMessage = new SimpleStringProperty("");
    private final IntegerProperty  appliedCount       = new SimpleIntegerProperty(0);
    private final IntegerProperty  alreadyAppliedCount = new SimpleIntegerProperty(0);
    private final IntegerProperty  skippedCount  = new SimpleIntegerProperty(0);
    private final IntegerProperty  failedCount   = new SimpleIntegerProperty(0);
    private final ObservableList<String> patchMessages = FXCollections.observableArrayList();

    private final DocxPatchService patchService = new DocxPatchService();
    private AnalysisProject currentProject;

    public void setProject(AnalysisProject project) {
        this.currentProject = project;
        updateCanPatch();
    }

    private void updateCanPatch() {
        boolean ok = currentProject != null
                && currentProject.getResult() != null
                && currentProject.getResult().labelChanges != null
                && !currentProject.getResult().labelChanges.isEmpty()
                && currentProject.getLabelFile() != null;  // ← labelFile, NEM labelStructure
        canPatch.set(ok);
    }

    public void applyPatch(File outputFile) {
        if (currentProject == null) return;

        running.set(true);
        patchMessages.clear();
        statusMessage.set("Előkészítés...");

        Task<DocxPatchService.PatchResult> task = new Task<>() {
            @Override
            protected DocxPatchService.PatchResult call() throws Exception {
                // Ha nincs struktúra (pl. betöltött projekt), kinyerjük most
                if (currentProject.getLabelStructure() == null) {
                    Platform.runLater(() -> statusMessage.set("Címke struktúra kinyerése..."));
                    DocxStructureExtractor extractor = new DocxStructureExtractor();
                    DocxStructure structure = extractor.extract(currentProject.getLabelFile());
                    currentProject.setLabelStructure(structure);
                }
                Platform.runLater(() -> statusMessage.set("Módosítások alkalmazása..."));
                return patchService.apply(
                        currentProject.getLabelStructure(),
                        currentProject.getResult().labelChanges,
                        outputFile
                );
            }
        };

        task.setOnSucceeded(e -> {
            DocxPatchService.PatchResult result = task.getValue();
            Platform.runLater(() -> {
                running.set(false);
                appliedCount.set(result.applied());
                alreadyAppliedCount.set(result.alreadyApplied());
                skippedCount.set(result.skipped());
                failedCount.set(result.failed());
                patchMessages.setAll(result.messages());
                statusMessage.set(String.format(
                        "Kész: %d alkalmazva, %d már alkalmazva, %d kihagyva, %d hiba",
                        result.applied(), result.alreadyApplied(), result.skipped(), result.failed()));
            });
        });

        task.setOnFailed(e -> {
            Platform.runLater(() -> {
                running.set(false);
                String msg = task.getException() != null
                        ? task.getException().getMessage() : "Ismeretlen hiba";
                statusMessage.set("Hiba: " + msg);
                patchMessages.add("✖ " + msg);
            });
        });

        Thread t = new Thread(task, "patch-thread");
        t.setDaemon(true);
        t.start();
    }

    public BooleanProperty  runningProperty()        { return running; }
    public BooleanProperty  canPatchProperty()       { return canPatch; }
    public StringProperty   statusMessageProperty()  { return statusMessage; }
    public IntegerProperty  appliedCountProperty()        { return appliedCount; }
    public IntegerProperty  alreadyAppliedCountProperty() { return alreadyAppliedCount; }
    public IntegerProperty  skippedCountProperty()   { return skippedCount; }
    public IntegerProperty  failedCountProperty()    { return failedCount; }
    public ObservableList<String> getPatchMessages() { return patchMessages; }
}