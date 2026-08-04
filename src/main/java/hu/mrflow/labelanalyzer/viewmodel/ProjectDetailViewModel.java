package hu.mrflow.labelanalyzer.viewmodel;

import hu.mrflow.labelanalyzer.model.AnalysisProject;
import hu.mrflow.labelanalyzer.model.AnalysisResult;
import hu.mrflow.labelanalyzer.service.AnalysisService;
import hu.mrflow.labelanalyzer.service.ProjectRepository;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.*;
import javafx.concurrent.Task;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

public class ProjectDetailViewModel extends BaseViewModel {

    private static final Logger log = LoggerFactory.getLogger(ProjectDetailViewModel.class);

    /** Az addNewProject() által adott alapértelmezett névminta ("Projekt 1", "Projekt 2", ...). */
    private static final Pattern DEFAULT_PROJECT_NAME = Pattern.compile("^Projekt \\d+$");

    private final StringProperty projectName     = new SimpleStringProperty("");
    private final ObjectProperty<File> oldDecisionFile = new SimpleObjectProperty<>();
    private final ObjectProperty<File> newDecisionFile = new SimpleObjectProperty<>();
    private final ObjectProperty<File> labelFile       = new SimpleObjectProperty<>();

    private final BooleanProperty running        = new SimpleBooleanProperty(false);
    private final DoubleProperty  progress       = new SimpleDoubleProperty(0.0);
    private final StringProperty  statusMessage  = new SimpleStringProperty("Kész az elemzés elindítására.");
    private final StringProperty  errorMessage   = new SimpleStringProperty("");
    private final StringProperty  elapsedTime    = new SimpleStringProperty("");
    private final BooleanProperty timerVisible   = new SimpleBooleanProperty(false);

    private final BooleanBinding canRun;

    private final AnalysisResultViewModel resultViewModel;
    private AnalysisProject currentProject;

    private final AnalysisService   analysisService = new AnalysisService();
    private final ProjectRepository repository      = ProjectRepository.getInstance();

    // Időzítő
    private Timeline elapsedTimer;
    private long     startTimeMs;

    private Runnable onProjectSaved;

    public ProjectDetailViewModel(AnalysisResultViewModel resultViewModel) {
        this.resultViewModel = resultViewModel;
        canRun = oldDecisionFile.isNotNull()
                .and(newDecisionFile.isNotNull())
                .and(labelFile.isNotNull())
                .and(running.not());
    }

    public void setOnProjectSaved(Runnable r) { this.onProjectSaved = r; }

    // ── Projekt betöltése ─────────────────────────────────────────────────────

    public void loadProject(AnalysisProject project) {
        this.currentProject = project;
        if (project == null) {
            projectName.set("");
            oldDecisionFile.set(null);
            newDecisionFile.set(null);
            labelFile.set(null);
            resultViewModel.clear();
            return;
        }
        projectName.set(project.getName());
        oldDecisionFile.set(project.getOldDecisionFile());
        newDecisionFile.set(project.getNewDecisionFile());
        labelFile.set(project.getLabelFile());

        if (project.getResult() != null) {
            resultViewModel.loadResult(project.getResult());
        } else {
            resultViewModel.clear();
        }
    }

    // ── Fájl kiválasztás ──────────────────────────────────────────────────────

    public void selectOldDecisionFile(File f) {
        oldDecisionFile.set(f);
        if (currentProject != null) { currentProject.setOldDecisionFile(f); saveCurrentProject(); }
    }

    public void selectNewDecisionFile(File f) {
        newDecisionFile.set(f);
        if (currentProject != null) { currentProject.setNewDecisionFile(f); saveCurrentProject(); }
    }

    public void selectLabelFile(File f) {
        labelFile.set(f);
        if (currentProject != null) { currentProject.setLabelFile(f); saveCurrentProject(); }
    }

    private void saveCurrentProject() {
        repository.save(currentProject);
        if (onProjectSaved != null) onProjectSaved.run();
    }

    // ── Elemzés futtatása ─────────────────────────────────────────────────────

    public void runAnalysis() {
        if (currentProject == null || !canRun.get()) return;

        log.info("Elemzés indítása: {}", currentProject.getName());

        running.set(true);
        progress.set(0.0);
        errorMessage.set("");
        statusMessage.set("Elemzés folyamatban…");
        currentProject.setStatus("Running");

        startTimer();

        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                analysisService.runAnalysis(currentProject, (pct, msg) ->
                        Platform.runLater(() -> {
                            progress.set(pct / 100.0);
                            statusMessage.set(msg);
                        })
                );
                return null;
            }
        };

        task.setOnSucceeded(e -> {
            stopTimer();
            running.set(false);
            progress.set(1.0);
            currentProject.setStatus("Done");
            currentProject.setLastRun(LocalDateTime.now());
            autoNameProjectIfDefault();
            resultViewModel.loadResult(currentProject.getResult());
            saveCurrentProject();
            log.info("Elemzés sikeresen befejezve: {}", currentProject.getName());
        });

        task.setOnFailed(e -> {
            stopTimer();
            running.set(false);
            currentProject.setStatus("Error");
            String msg = task.getException() != null
                    ? task.getException().getMessage() : "Ismeretlen hiba";
            errorMessage.set(msg);
            statusMessage.set("Hiba: " + msg);
            log.error("Elemzés hiba [{}]: {}", currentProject.getName(), msg, task.getException());
        });

        Thread t = new Thread(task, "analysis-thread");
        t.setDaemon(true);
        t.start();
    }

    // ── Időzítő ───────────────────────────────────────────────────────────────

    private void startTimer() {
        startTimeMs = System.currentTimeMillis();
        timerVisible.set(true);
        elapsedTime.set("0:00");

        elapsedTimer = new Timeline(
                new KeyFrame(Duration.seconds(1), e -> {
                    long elapsed = (System.currentTimeMillis() - startTimeMs) / 1000;
                    long minutes = elapsed / 60;
                    long seconds = elapsed % 60;
                    elapsedTime.set(String.format("%d:%02d", minutes, seconds));
                })
        );
        elapsedTimer.setCycleCount(Timeline.INDEFINITE);
        elapsedTimer.play();
    }

    private void stopTimer() {
        if (elapsedTimer != null) {
            elapsedTimer.stop();
            elapsedTimer = null;
        }
        // Mutassuk a végső időt még 3 másodpercig, aztán eltüntetjük
        Timeline hideTimer = new Timeline(
                new KeyFrame(Duration.seconds(3), e -> timerVisible.set(false))
        );
        hideTimer.setCycleCount(1);
        hideTimer.play();
    }

    @Override
    public void dispose() {
        if (elapsedTimer != null) elapsedTimer.stop();
    }


    public void renameCurrentProject(String newName) {
        if (currentProject == null || newName == null || newName.isBlank()) return;
        currentProject.setName(newName.trim());
        projectName.set(newName.trim());
        saveCurrentProject();
    }

    /**
     * Ha a projekt neve még az automatikus "Projekt N" alapértelmezett formátumban
     * van, az elemzés eredményéből kinyert termékNév alapján átnevezi.
     * Kézzel átnevezett projektet nem érint.
     */
    private void autoNameProjectIfDefault() {
        if (currentProject == null || currentProject.getResult() == null) return;
        AnalysisResult.ProjectInfo info = currentProject.getResult().project;
        if (info == null || info.productName == null || info.productName.isBlank()) return;

        String currentName = currentProject.getName();
        if (currentName != null && DEFAULT_PROJECT_NAME.matcher(currentName.trim()).matches()) {
            renameCurrentProject(info.productName.trim());
            log.info("Projekt automatikus elnevezése: {}", info.productName.trim());
        }
    }

    // ── Property accessors ────────────────────────────────────────────────────

    public StringProperty  projectNameProperty()          { return projectName; }
    public ObjectProperty<File> oldDecisionFileProperty() { return oldDecisionFile; }
    public ObjectProperty<File> newDecisionFileProperty() { return newDecisionFile; }
    public ObjectProperty<File> labelFileProperty()       { return labelFile; }
    public BooleanProperty runningProperty()              { return running; }
    public DoubleProperty  progressProperty()             { return progress; }
    public StringProperty  statusMessageProperty()        { return statusMessage; }
    public StringProperty  errorMessageProperty()         { return errorMessage; }
    public StringProperty  elapsedTimeProperty()          { return elapsedTime; }
    public BooleanProperty timerVisibleProperty()         { return timerVisible; }
    public BooleanBinding  canRunProperty()               { return canRun; }
}