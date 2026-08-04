package hu.mrflow.labelanalyzer.view;

import hu.mrflow.labelanalyzer.model.AnalysisResult;
import hu.mrflow.labelanalyzer.viewmodel.AnalysisResultViewModel;
import hu.mrflow.labelanalyzer.viewmodel.PatchViewModel;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;

import java.io.File;

public class ResultTabsController {

    @FXML private Label productNameLabel;
    @FXML private Label countryLabel;
    @FXML private Label languageLabel;
    @FXML private Label oldAuthLabel;
    @FXML private Label newAuthLabel;
    @FXML private Label diffCountLabel;
    @FXML private Label changeCountLabel;
    @FXML private Label warnCountLabel;

    @FXML private TableView<AnalysisResult.DecisionDifference> differencesTable;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffIdCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffCategoryCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffFieldCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffTypeCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffOldCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffNewCol;
    @FXML private TableColumn<AnalysisResult.DecisionDifference, String> diffImpactCol;
    @FXML private TextArea differenceDetailArea;

    @FXML private TableView<AnalysisResult.LabelChange> changesTable;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgStatusCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgIdCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgOperationCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgConfidenceCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgSectionCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgAnchorCol;
    @FXML private TableColumn<AnalysisResult.LabelChange, String> chgReasonCol;
    @FXML private TextArea oldTextArea;
    @FXML private TextArea newTextArea;
    @FXML private Label    reviewNoteLabel;

    @FXML private Label       outputFileLabel;
    @FXML private Button      applyPatchButton;
    @FXML private ProgressBar patchProgressBar;
    @FXML private Label       patchStatusLabel;
    @FXML private HBox        patchSummaryBox;
    @FXML private Label       appliedCountLabel;
    @FXML private Label       alreadyAppliedCountLabel;
    @FXML private Label       skippedCountLabel;
    @FXML private Label       failedCountLabel;
    @FXML private ListView<String> patchLogList;

    @FXML private VBox warningsBox;

    @FXML private TableView<AnalysisResult.UnchangedSection> unchangedTable;
    @FXML private TableColumn<AnalysisResult.UnchangedSection, String> unchangedSectionCol;
    @FXML private TableColumn<AnalysisResult.UnchangedSection, String> unchangedReasonCol;

    private AnalysisResultViewModel resultViewModel;
    private PatchViewModel patchViewModel;
    private File selectedOutputFile;

    @FXML
    private void initialize() {
        differencesTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        changesTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        unchangedTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    public void setViewModel(AnalysisResultViewModel resultVm, PatchViewModel patchVm) {
        this.resultViewModel = resultVm;
        this.patchViewModel  = patchVm;
        bindSummaryTab(resultVm);
        bindDifferencesTab(resultVm);
        bindChangesTab(resultVm);
        bindPatchTab(patchVm);
        bindWarningsTab(resultVm);
        bindUnchangedTab(resultVm);
    }

    private void bindSummaryTab(AnalysisResultViewModel vm) {
        productNameLabel.textProperty().bind(vm.productNameProperty());
        countryLabel.textProperty().bind(vm.countryProperty());
        languageLabel.textProperty().bind(vm.languageProperty());
        oldAuthLabel.textProperty().bind(vm.oldAuthorizationIdProperty());
        newAuthLabel.textProperty().bind(vm.newAuthorizationIdProperty());
        diffCountLabel.textProperty().bind(vm.differenceCountProperty().asString());
        changeCountLabel.textProperty().bind(vm.labelChangeCountProperty().asString());
        warnCountLabel.textProperty().bind(vm.warningCountProperty().asString());
    }

    private void bindDifferencesTab(AnalysisResultViewModel vm) {
        diffIdCol.setCellValueFactory(c       -> new SimpleStringProperty(nvl(c.getValue().id)));
        diffCategoryCol.setCellValueFactory(c -> new SimpleStringProperty(nvl(c.getValue().category)));
        diffFieldCol.setCellValueFactory(c    -> new SimpleStringProperty(nvl(c.getValue().field)));
        diffTypeCol.setCellValueFactory(c     -> new SimpleStringProperty(nvl(c.getValue().changeType)));
        diffOldCol.setCellValueFactory(c      -> new SimpleStringProperty(nvl(c.getValue().oldValue)));
        diffNewCol.setCellValueFactory(c      -> new SimpleStringProperty(nvl(c.getValue().newValue)));
        diffImpactCol.setCellValueFactory(c   -> new SimpleStringProperty(nvl(c.getValue().impactSummary)));
        differencesTable.setItems(vm.getDifferences());
        differencesTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, sel) -> vm.selectedDifferenceProperty().set(sel));
        differenceDetailArea.textProperty().bind(vm.differenceDetailTextProperty());
    }

    private void bindChangesTab(AnalysisResultViewModel vm) {
        chgStatusCol.setCellValueFactory(c -> new SimpleStringProperty(nvl(c.getValue().status)));
        chgStatusCol.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setGraphic(null); return; }
                Circle dot = new Circle(6, statusColor(item));
                Label lbl  = new Label(" " + item);
                HBox box   = new HBox(dot, lbl);
                box.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                setGraphic(box); setText(null);
            }
        });
        chgIdCol.setCellValueFactory(c         -> new SimpleStringProperty(nvl(c.getValue().id)));
        chgOperationCol.setCellValueFactory(c  -> new SimpleStringProperty(nvl(c.getValue().operation)));
        chgConfidenceCol.setCellValueFactory(c -> new SimpleStringProperty(nvl(c.getValue().confidence)));
        chgSectionCol.setCellValueFactory(c    -> new SimpleStringProperty(
                c.getValue().labelLocation != null ? nvl(c.getValue().labelLocation.section) : ""));
        chgAnchorCol.setCellValueFactory(c     -> new SimpleStringProperty(
                c.getValue().labelLocation != null ? nvl(c.getValue().labelLocation.paragraphAnchor) : ""));
        chgReasonCol.setCellValueFactory(c     -> new SimpleStringProperty(nvl(c.getValue().changeReason)));
        changesTable.setItems(vm.getLabelChanges());
        changesTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, sel) -> vm.selectedLabelChangeProperty().set(sel));
        oldTextArea.textProperty().bind(vm.labelChangeOldTextProperty());
        newTextArea.textProperty().bind(vm.labelChangeNewTextProperty());
        reviewNoteLabel.textProperty().bind(vm.labelChangeReviewNoteProperty());
    }

    private void bindPatchTab(PatchViewModel vm) {
        applyPatchButton.disableProperty().bind(
                vm.canPatchProperty().not().or(vm.runningProperty()));
        patchProgressBar.visibleProperty().bind(vm.runningProperty());
        patchStatusLabel.textProperty().bind(vm.statusMessageProperty());
        appliedCountLabel.textProperty().bind(vm.appliedCountProperty().asString());
        alreadyAppliedCountLabel.textProperty().bind(vm.alreadyAppliedCountProperty().asString());
        skippedCountLabel.textProperty().bind(vm.skippedCountProperty().asString());
        failedCountLabel.textProperty().bind(vm.failedCountProperty().asString());
        patchLogList.setItems(vm.getPatchMessages());
        vm.appliedCountProperty().addListener((obs, old, val) -> {
            boolean hasResult = val.intValue() > 0
                    || vm.alreadyAppliedCountProperty().get() > 0
                    || vm.skippedCountProperty().get() > 0
                    || vm.failedCountProperty().get() > 0;
            patchSummaryBox.setVisible(hasResult);
            patchSummaryBox.setManaged(hasResult);
        });
    }

    @FXML
    private void onBrowseOutput() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Módosított DOCX mentési helye");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Word dokumentum", "*.docx"));
        File f = chooser.showSaveDialog(applyPatchButton.getScene().getWindow());
        if (f != null) {
            selectedOutputFile = f;
            outputFileLabel.setText(f.getAbsolutePath());
        }
    }

    @FXML
    private void onClearOutput() {
        selectedOutputFile = null;
        outputFileLabel.setText("Nincs kiválasztva (eredeti fájl felülírása)");
    }

    @FXML
    private void onApplyPatch() {
        if (patchViewModel == null) return;
        String targetDesc = selectedOutputFile != null
                ? selectedOutputFile.getName()
                : "az eredeti fájl (biztonsági másolat készül)";
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Módosítások alkalmazása");
        confirm.setHeaderText("Biztosan alkalmazod a módosításokat?");
        confirm.setContentText("Cél: " + targetDesc
                + "\n\nAz eredeti fájlról automatikusan biztonsági másolat készül.");
        confirm.initOwner(applyPatchButton.getScene().getWindow());
        confirm.showAndWait().ifPresent(bt -> {
            if (bt == ButtonType.OK) patchViewModel.applyPatch(selectedOutputFile);
        });
    }

    private void bindWarningsTab(AnalysisResultViewModel vm) {
        vm.getWarnings().addListener(
                (javafx.collections.ListChangeListener<AnalysisResult.Warning>) c -> rebuildWarnings(vm));
    }

    private void rebuildWarnings(AnalysisResultViewModel vm) {
        warningsBox.getChildren().clear();
        if (vm.getWarnings().isEmpty()) {
            warningsBox.getChildren().add(new Label("Nincs figyelmeztetés."));
            return;
        }
        for (AnalysisResult.Warning w : vm.getWarnings()) {
            String affected = w.affectedChanges != null ? String.join(", ", w.affectedChanges) : "–";
            TitledPane tp = new TitledPane(
                    "[" + nvl(w.severity) + "] " + nvl(w.message),
                    new Label("Érintett változások: " + affected));
            tp.setCollapsible(true); tp.setExpanded(false);
            tp.getStyleClass().add("warning-" + (w.severity != null ? w.severity.toLowerCase() : "info"));
            warningsBox.getChildren().add(tp);
        }
    }

    private void bindUnchangedTab(AnalysisResultViewModel vm) {
        unchangedSectionCol.setCellValueFactory(c -> new SimpleStringProperty(nvl(c.getValue().section)));
        unchangedReasonCol.setCellValueFactory(c  -> new SimpleStringProperty(nvl(c.getValue().reason)));
        unchangedTable.setItems(vm.getUnchangedSections());
    }

    private String nvl(String s) { return s != null ? s : ""; }

    private Color statusColor(String status) {
        return switch (status != null ? status : "") {
            case "required"    -> Color.web("#e74c3c");
            case "recommended" -> Color.web("#f39c12");
            case "check"       -> Color.web("#3498db");
            default            -> Color.GRAY;
        };
    }
}