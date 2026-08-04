package hu.mrflow.labelanalyzer.view;

import hu.mrflow.labelanalyzer.service.UpdateService;
import hu.mrflow.labelanalyzer.viewmodel.MainViewModel;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Controller a MainView.fxml-hez.
 *
 * Felelőssége:
 *  - MainViewModel létrehozása és szétosztása a gyermek controllerek közt
 *  - Menüesemények kezelése (new project, settings, exit, about)
 *
 * Semmilyen UI logikát NEM tartalmaz – az a ViewModel-ben él.
 */
public class MainController {

    // A gyermek controllereket az FXML fx:include injekcióval adja át,
    // a mező neve: <fx:id>Controller konvenció szerint.
    @FXML private ProjectListController   projectListController;
    @FXML private ProjectDetailController projectDetailController;
    @FXML private MenuBar menuBar;

    private MainViewModel mainViewModel;
    private final UpdateService updateService = new UpdateService();

    @FXML
    private void initialize() {
        mainViewModel = new MainViewModel();
        projectListController.setViewModel(mainViewModel.getListViewModel());
        projectDetailController.setViewModels(
                mainViewModel.getDetailViewModel(),
                mainViewModel.getResultViewModel(),
                mainViewModel.getPatchViewModel()
        );

        // Csendes, automatikus frissítés-ellenőrzés induláskor
        checkForUpdatesAsync(false);
    }

    // ── Menüesemények ─────────────────────────────────────────────────────────

    @FXML
    private void onNewProject() {
        mainViewModel.getListViewModel().addNewProject();
    }

    @FXML
    private void onSettings() {
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource("SettingsView.fxml"));
            DialogPane pane = loader.load();
            SettingsController ctrl = loader.getController();
            ctrl.setViewModel(mainViewModel.getSettingsViewModel());

            javafx.scene.control.Dialog<Void> dialog = new javafx.scene.control.Dialog<>();
            dialog.setDialogPane(pane);
            dialog.setTitle("Beállítások");
            dialog.initOwner(getWindow());
            dialog.setResultConverter(bt -> {
                if (bt == javafx.scene.control.ButtonType.OK) ctrl.save();
                return null;
            });
            dialog.showAndWait();
        } catch (IOException e) {
            showError("Nem sikerült megnyitni a beállítások ablakot:\n" + e.getMessage());
        }
    }

    @FXML
    private void onExit() {
        mainViewModel.dispose();
        getWindow().hide();
    }

    @FXML
    private void onViewLogs() {
        Path logFile = Path.of(System.getProperty("user.home"), ".labelanalyzer", "logs", "app.log");

        TextArea textArea = new TextArea();
        textArea.setEditable(false);
        textArea.setWrapText(false);
        textArea.setStyle("-fx-font-family: 'Monospaced';");
        textArea.setPrefSize(900, 600);

        Runnable reload = () -> {
            textArea.setText(readLastLines(logFile, 1000));
            textArea.positionCaret(textArea.getLength());
        };
        reload.run();

        ButtonType refreshButtonType     = new ButtonType("Frissítés",          ButtonBar.ButtonData.LEFT);
        ButtonType openFolderButtonType  = new ButtonType("Mappa megnyitása",   ButtonBar.ButtonData.LEFT);

        Dialog<Void> dialog = new Dialog<>();
        dialog.setTitle("Naplófájl");
        dialog.setHeaderText(logFile.toString());
        dialog.getDialogPane().setContent(textArea);
        dialog.getDialogPane().getButtonTypes().addAll(refreshButtonType, openFolderButtonType, ButtonType.CLOSE);
        dialog.initOwner(getWindow());

        Button refreshButton = (Button) dialog.getDialogPane().lookupButton(refreshButtonType);
        refreshButton.addEventFilter(ActionEvent.ACTION, ev -> { reload.run(); ev.consume(); });

        Button openFolderButton = (Button) dialog.getDialogPane().lookupButton(openFolderButtonType);
        openFolderButton.addEventFilter(ActionEvent.ACTION, ev -> {
            ev.consume();
            try {
                Desktop.getDesktop().open(logFile.getParent().toFile());
            } catch (Exception e) {
                showError("Nem sikerült megnyitni a naplók mappáját:\n" + e.getMessage());
            }
        });

        dialog.showAndWait();
    }

    private String readLastLines(Path file, int maxLines) {
        if (!Files.exists(file)) return "(A naplófájl még nem létezik: " + file + ")";
        try {
            List<String> lines = Files.readAllLines(file);
            int from = Math.max(0, lines.size() - maxLines);
            return String.join("\n", lines.subList(from, lines.size()));
        } catch (IOException e) {
            return "Nem sikerült beolvasni a naplófájlt: " + e.getMessage();
        }
    }

    @FXML
    private void onCheckForUpdates() {
        checkForUpdatesAsync(true);
    }

    /**
     * @param manual ha true, a felhasználó kezdeményezte (menüből) – ilyenkor akkor is
     *               visszajelzünk, ha nincs frissítés, vagy hiba történt. Induláskori,
     *               automatikus ellenőrzésnél (manual=false) csendben maradunk, csak
     *               tényleges frissítés esetén szólunk.
     */
    private void checkForUpdatesAsync(boolean manual) {
        Task<Optional<UpdateService.UpdateInfo>> task = new Task<>() {
            @Override
            protected Optional<UpdateService.UpdateInfo> call() {
                return updateService.checkForUpdate();
            }
        };
        task.setOnSucceeded(e -> {
            Optional<UpdateService.UpdateInfo> info = task.getValue();
            if (info.isPresent()) {
                handleUpdateAvailable(info.get());
            } else if (manual) {
                Alert a = new Alert(Alert.AlertType.INFORMATION,
                        "Nincs elérhető frissítés – a legfrissebb verziót használod.");
                a.setHeaderText("Frissítések keresése");
                a.initOwner(getWindow());
                a.showAndWait();
            }
        });
        task.setOnFailed(e -> {
            if (manual) {
                String msg = task.getException() != null ? task.getException().getMessage() : "Ismeretlen hiba";
                showError("Nem sikerült ellenőrizni a frissítéseket:\n" + msg);
            }
        });
        Thread t = new Thread(task, "update-check-thread");
        t.setDaemon(true);
        t.start();
    }

    private void handleUpdateAvailable(UpdateService.UpdateInfo info) {
        boolean canAutoInstall = updateService.isRunningAsPackagedWindowsApp();

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Frissítés elérhető");
        confirm.setHeaderText("Elérhető egy újabb verzió: " + info.version());
        confirm.initOwner(getWindow());

        if (canAutoInstall) {
            confirm.setContentText("Szeretnéd most letölteni és telepíteni?\n" +
                    "A telepítés után az alkalmazás automatikusan újraindul.");
            confirm.getButtonTypes().setAll(ButtonType.YES, ButtonType.NO);
            confirm.showAndWait().ifPresent(bt -> {
                if (bt == ButtonType.YES) runAutoUpdate(info);
            });
        } else {
            confirm.setContentText("Az automatikus telepítés csak a csomagolt Windows verzióból érhető el.\n" +
                    "Töltsd le kézzel innen:\n" + info.releaseUrl());
            confirm.getButtonTypes().setAll(ButtonType.OK);
            confirm.showAndWait();
        }
    }

    private void runAutoUpdate(UpdateService.UpdateInfo info) {
        Label statusLabel = new Label("Előkészítés...");
        ProgressIndicator spinner = new ProgressIndicator();
        spinner.setMaxSize(32, 32);
        VBox box = new VBox(12, spinner, statusLabel);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(20));

        Dialog<Void> progressDialog = new Dialog<>();
        progressDialog.setTitle("Frissítés telepítése");
        progressDialog.initOwner(getWindow());
        progressDialog.getDialogPane().setContent(box);
        progressDialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        Button cancelBtn = (Button) progressDialog.getDialogPane().lookupButton(ButtonType.CANCEL);
        cancelBtn.setDisable(true);

        Task<Void> installTask = new Task<>() {
            @Override
            protected Void call() throws Exception {
                updateService.downloadAndInstall(info, msg -> Platform.runLater(() -> statusLabel.setText(msg)));
                return null;
            }
        };
        installTask.setOnSucceeded(e -> {
            progressDialog.close();
            mainViewModel.dispose();
            Platform.exit();
            System.exit(0);
        });
        installTask.setOnFailed(e -> {
            progressDialog.close();
            String msg = installTask.getException() != null
                    ? installTask.getException().getMessage() : "Ismeretlen hiba";
            showError("Nem sikerült telepíteni a frissítést:\n" + msg);
        });

        Thread t = new Thread(installTask, "update-install-thread");
        t.setDaemon(true);
        t.start();

        progressDialog.show();
    }

    @FXML
    private void onAbout() {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Névjegy");
        alert.setHeaderText("LabelAnalyzer v2.0");
        alert.setContentText("""
            Növényvédő szer engedélyhatározat-összehasonlító
            és címkemódosítás-elemző rendszer.

            Architektúra: JavaFX · FXML · MVVM

            Támogatott AI szolgáltatók:
              • OpenAI (ChatGPT)
              • Anthropic (Claude)
              • Google (Gemini)
            """);
        alert.initOwner(getWindow());
        alert.showAndWait();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Window getWindow() {
        // A stage-t a menuBar-ból kérjük el, ami biztosan injektálódik
        return menuBar.getScene().getWindow();
    }

    private void showError(String msg) {
        Alert a = new Alert(Alert.AlertType.ERROR, msg);
        a.setHeaderText("Hiba");
        a.showAndWait();
    }
}
