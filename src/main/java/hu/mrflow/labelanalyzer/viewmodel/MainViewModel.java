package hu.mrflow.labelanalyzer.viewmodel;

import hu.mrflow.labelanalyzer.model.AnalysisProject;

/**
 * Gyökér ViewModel.
 *
 * Létrehozza és összeköti a gyermek ViewModel-eket:
 *   - ProjectListViewModel   → projektek listája + kiválasztás
 *   - ProjectDetailViewModel → fájlok, futtatás, progress
 *   - AnalysisResultViewModel → elemzés eredménye (megosztott a Detail és a Result nézet közt)
 *   - AppSettingsViewModel   → API beállítások
 *
 * A MainController ezt az egy objektumot kapja meg és elosztja
 * a gyermek Controller-eknek.
 */
public class MainViewModel extends BaseViewModel {

    private final AnalysisResultViewModel resultViewModel  = new AnalysisResultViewModel();
    private final ProjectDetailViewModel  detailViewModel  = new ProjectDetailViewModel(resultViewModel);
    private final ProjectListViewModel    listViewModel    = new ProjectListViewModel();
    private final AppSettingsViewModel    settingsViewModel = new AppSettingsViewModel();
    private final PatchViewModel          patchViewModel = new PatchViewModel();

    public MainViewModel() {

        // Kiválasztás változásakor töltsd be a projektet a detail VM-be
        listViewModel.selectedProjectProperty().addListener(
                (obs, old, selected) -> {
                    detailViewModel.loadProject(selected);
                    patchViewModel.setProject(selected);   // ← ezt add hozzá
                });

        // Frissítsd a lista cella megjelenítését ha a státusz változik
        // (ObservableList nem figyeli a belső mezőket automatikusan,
        //  ezért a detail VM running property-jét figyeljük)
        detailViewModel.runningProperty().addListener((obs, wasRunning, isRunning) -> {
            AnalysisProject p = listViewModel.getSelectedProject();
            if (p == null) return;
            if (isRunning) {
                p.setStatus("Running");
            } else if (!detailViewModel.errorMessageProperty().get().isBlank()) {
                p.setStatus("Error");
            } else if (p.getResult() != null) {
                p.setStatus("Done");
            }
            if (!isRunning) {
                // Az elemzés lefutása után a canPatch-et is újra kell számolni –
                // a hasResultProperty listener nem tüzel, ha ismételt futtatásnál
                // az érték már korábban is true volt.
                patchViewModel.setProject(p);
            }
            // ListView frissítése: replace trick
            int idx = listViewModel.getProjects().indexOf(p);
            if (idx >= 0) {
                listViewModel.getProjects().set(idx, p);
            }
        });

        // Projekt mentésekor (pl. átnevezés a fejlécben) frissítsd a lista celláját
        detailViewModel.setOnProjectSaved(() -> {
            AnalysisProject p = listViewModel.getSelectedProject();
            if (p == null) return;
            int idx = listViewModel.getProjects().indexOf(p);
            if (idx >= 0) {
                listViewModel.getProjects().set(idx, p);
            }
        });

        // MainViewModel konstruktorban:
        detailViewModel.projectNameProperty().addListener((obs, old, newName) -> {
            AnalysisProject p = listViewModel.getSelectedProject();
            if (p != null && newName != null && !newName.equals(old)) {
                listViewModel.renameProject(p, newName);
            }
        });

        // A resultViewModel hasResult property-jét figyeljük
        resultViewModel.hasResultProperty().addListener((obs, old, hasResult) -> {
            patchViewModel.setProject(listViewModel.getSelectedProject());
        });

        detailViewModel.loadProject(listViewModel.getSelectedProject());
    }

    // ── Accessors ─────────────────────────────────────────────────────────────

    public ProjectListViewModel    getListViewModel()     { return listViewModel; }
    public ProjectDetailViewModel  getDetailViewModel()   { return detailViewModel; }
    public AnalysisResultViewModel getResultViewModel()   { return resultViewModel; }
    public AppSettingsViewModel    getSettingsViewModel() { return settingsViewModel; }


    // A getResultViewModel() getter mellé:
    public PatchViewModel getPatchViewModel() { return patchViewModel; }

    @Override
    public void dispose() {
        listViewModel.dispose();
        detailViewModel.dispose();
        resultViewModel.dispose();
        settingsViewModel.dispose();
    }
}
