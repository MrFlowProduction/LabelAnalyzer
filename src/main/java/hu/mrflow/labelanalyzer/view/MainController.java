package hu.mrflow.labelanalyzer.view;

import hu.mrflow.labelanalyzer.viewmodel.MainViewModel;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TextArea;
import javafx.stage.Window;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

    @FXML
    private void initialize() {
        mainViewModel = new MainViewModel();
        projectListController.setViewModel(mainViewModel.getListViewModel());
        projectDetailController.setViewModels(
                mainViewModel.getDetailViewModel(),
                mainViewModel.getResultViewModel(),
                mainViewModel.getPatchViewModel()
        );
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
