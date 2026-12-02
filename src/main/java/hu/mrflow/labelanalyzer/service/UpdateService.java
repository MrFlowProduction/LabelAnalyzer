package hu.mrflow.labelanalyzer.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import hu.mrflow.labelanalyzer.config.AppVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Automatikus frissítés-ellenőrzés és -telepítés Windows alatt, GitHub Releases alapján.
 *
 * Elvárt release összeállítás: a GitHub release-hez csatolt ZIP asset neve tartalmazza
 * a "win" szót és ".zip"-re végződik (pl. "LabelAnalyzer-windows-1.2.3.zip"), és a teljes
 * Windows telepítési mappa tartalmát foglalja magába, a release workflow "app-dist"
 * elrendezésével:
 * <pre>
 *   LabelAnalyzer.exe   (launch4j indító)
 *   app\app.jar         (fat jar)
 *   runtime\            (bundled JRE)
 *   javafx\             (JavaFX modulok + natív dll-ek)
 * </pre>
 * A telepítő (Inno Setup) ugyanezt a mappaszerkezetet telepíti, így a ZIP alapú frissítés
 * a telepített és a kicsomagolt (hordozható) változatnál is működik.
 *
 * Csak akkor kínál automatikus frissítést, ha az app ténylegesen a csomagolt exe
 * mellé telepített jar-ból fut (nem mvn javafx:run fejlesztői módból).
 */
public class UpdateService {

    private static final Logger log = LoggerFactory.getLogger(UpdateService.class);

    private static final String REPO = "MrFlowProduction/LabelAnalyzer";
    private static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String EXE_NAME = "LabelAnalyzer.exe";
    /** A jar mappája a telepítési gyökérhez képest (app-dist\app\app.jar). */
    private static final String JAR_DIR_NAME = "app";

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    public record UpdateInfo(String version, String assetName, String downloadUrl, String releaseUrl) {}

    /** Lekérdezi a legfrissebb GitHub release-t, és visszaadja, ha az újabb a jelenleg futó verziónál. */
    public Optional<UpdateInfo> checkForUpdate() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(LATEST_RELEASE_URL))
                    .timeout(Duration.ofSeconds(10))
                    .header("Accept", "application/vnd.github+json")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("GitHub release lekérdezés sikertelen: HTTP {}", response.statusCode());
                return Optional.empty();
            }

            JsonNode json = mapper.readTree(response.body());
            String tag = json.path("tag_name").asText("");
            String remoteVersion = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            if (remoteVersion.isBlank() || !isNewer(remoteVersion, AppVersion.current())) {
                return Optional.empty();
            }

            for (JsonNode asset : json.path("assets")) {
                String name = asset.path("name").asText("");
                String lower = name.toLowerCase();
                if (lower.contains("win") && lower.endsWith(".zip")) {
                    String url = asset.path("browser_download_url").asText(null);
                    if (url == null) continue;
                    return Optional.of(new UpdateInfo(remoteVersion, name, url, json.path("html_url").asText("")));
                }
            }
            log.warn("Van újabb verzió ({}), de nem található hozzá Windows ZIP csomag a release-ben.", remoteVersion);
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Frissítés-ellenőrzés sikertelen: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** Csak akkor van értelme automatikus frissítést kínálni, ha csomagolt Windows telepítésből fut az app. */
    public boolean isRunningAsPackagedWindowsApp() {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) return false;
        return currentExePath().isPresent();
    }

    /**
     * A jelenleg futó kód forrás-jar-ja alapján határozza meg a telepítési mappát –
     * ez megbízhatóbb, mint a folyamat parancssorát nézni, mert a launch4j
     * alapértelmezetten külön java(w).exe folyamatot indít, nem JNI-vel ágyazza be a JVM-et.
     * A jar a telepítési gyökér "app" almappájában van, ezért a gyökér a jar mappájának szülője.
     */
    private Optional<Path> currentInstallDir() {
        try {
            Path codeSource = Path.of(
                    UpdateService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(codeSource) || !codeSource.toString().toLowerCase().endsWith(".jar")) {
                return Optional.empty(); // fejlesztői futtatás (classes mappa), nincs csomagolt telepítés
            }
            Path jarDir = codeSource.getParent();
            if (jarDir == null || jarDir.getParent() == null
                    || !jarDir.getFileName().toString().equalsIgnoreCase(JAR_DIR_NAME)) {
                return Optional.empty(); // nem a csomagolt (app\app.jar) elrendezésből fut
            }
            return Optional.of(jarDir.getParent());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private Optional<Path> currentExePath() {
        return currentInstallDir()
                .map(dir -> dir.resolve(EXE_NAME))
                .filter(Files::exists);
    }

    /**
     * Letölti és kicsomagolja az új verziót, majd egy különálló .bat szkriptet indít,
     * ami megvárja az alkalmazás (a label-analyzer.exe folyamat) kilépését, felülírja a
     * telepítési mappát, és újraindítja az exe-t. A hívó felelőssége, hogy ez után
     * lezárja az alkalmazást (Platform.exit() / System.exit()).
     */
    public void downloadAndInstall(UpdateInfo info, Consumer<String> progress) throws Exception {
        Path exePath = currentExePath()
                .orElseThrow(() -> new IllegalStateException("Nem csomagolt Windows telepítésből fut az alkalmazás."));
        Path installDir = exePath.getParent();

        progress.accept("Letöltés: " + info.assetName());
        Path zipFile = Files.createTempFile("labelanalyzer-update-", ".zip");
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(info.downloadUrl()))
                .timeout(Duration.ofMinutes(5))
                .GET()
                .build();
        HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(zipFile));
        if (response.statusCode() != 200) {
            throw new IOException("Letöltési hiba: HTTP " + response.statusCode());
        }

        progress.accept("Kicsomagolás...");
        Path stagingDir = Files.createTempDirectory("labelanalyzer-update-staging-");
        unzip(zipFile, stagingDir);

        progress.accept("Frissítő szkript előkészítése...");
        Path batScript = writeUpdaterScript(stagingDir, installDir, exePath, ProcessHandle.current().pid());

        progress.accept("Frissítés indítása – az alkalmazás hamarosan újraindul...");
        new ProcessBuilder("cmd.exe", "/c", "start", "\"LabelAnalyzer frissítés\"", "/min", batScript.toString())
                .directory(installDir.toFile())
                .start();
    }

    private void unzip(Path zipFile, Path targetDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path outPath = targetDir.resolve(entry.getName()).normalize();
                if (!outPath.startsWith(targetDir)) {
                    throw new IOException("Nem biztonságos ZIP bejegyzés: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(outPath);
                } else {
                    Files.createDirectories(outPath.getParent());
                    Files.copy(zis, outPath, StandardCopyOption.REPLACE_EXISTING);
                }
                zis.closeEntry();
            }
        }
    }

    /**
     * A frissítő .bat: megvárja, míg a jelenlegi JVM folyamat (PID alapján) eltűnik a
     * folyamatlistáról (max 60 mp-ig), aztán robocopy-val (felülírva, de a célon
     * esetlegesen megmaradó extra fájlokat nem törölve) átmásolja az új verziót,
     * újraindítja az exe-t, majd önmagát törli.
     *
     * Azért a PID-re várunk és nem a LabelAnalyzer.exe-re, mert a launch4j indító a
     * javaw.exe elindítása után azonnal kilép – a fájlokat (app.jar, runtime\) a JVM
     * folyamat tartja nyitva, amíg az alkalmazás fut.
     */
    private Path writeUpdaterScript(Path stagingDir, Path installDir, Path exePath, long pid) throws IOException {
        Path bat = Files.createTempFile("labelanalyzer-updater-", ".bat");
        String template = """
                @echo off
                setlocal enabledelayedexpansion
                set /a COUNT=0
                :waitloop
                tasklist /FI "PID eq __PID__" /NH 2>NUL | find "__PID__" >NUL
                if not errorlevel 1 (
                    if !COUNT! GEQ 60 goto :copy
                    set /a COUNT+=1
                    timeout /t 1 /nobreak >NUL
                    goto :waitloop
                )
                :copy
                robocopy "__STAGING__" "__INSTALL__" /E /IS /IT /R:3 /W:1 >NUL
                start "" "__EXE__"
                del "%~f0"
                """;
        String script = template
                .replace("__PID__", Long.toString(pid))
                .replace("__STAGING__", stagingDir.toString())
                .replace("__INSTALL__", installDir.toString())
                .replace("__EXE__", exePath.toString());
        Files.writeString(bat, script);
        return bat;
    }

    /** Egyszerű, pontokkal tagolt verziószám-összehasonlítás (pl. "1.2.0" vs "1.10.0"). */
    private boolean isNewer(String remote, String current) {
        int[] r = parseVersion(remote);
        int[] c = parseVersion(current);
        int len = Math.max(r.length, c.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? r[i] : 0;
            int cv = i < c.length ? c[i] : 0;
            if (rv != cv) return rv > cv;
        }
        return false;
    }

    private int[] parseVersion(String v) {
        String[] parts = v.split("[.\\-+]");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                result[i] = Integer.parseInt(parts[i].replaceAll("\\D", ""));
            } catch (NumberFormatException e) {
                result[i] = 0;
            }
        }
        return result;
    }
}
