; LabelAnalyzer – Windows telepítő (Inno Setup 6)
;
; A release workflow (.github/workflows/release.yml) által összerakott "app-dist"
; mappát csomagolja egyetlen setup.exe-be: benne van a Temurin JRE (runtime\),
; a JavaFX natív könyvtárak (javafx\), az app jar (app\) és a launch4j exe.
;
; Fordítás (Windows):
;   ISCC.exe /DAppVer=1.2.3 /DSrcDir=..\app-dist /DOutDir=..\ installer\LabelAnalyzer.iss
;
; Felhasználói szintű telepítés (nem kell rendszergazdai jog), alapértelmezés szerint
; a %LOCALAPPDATA%\Programs\LabelAnalyzer mappába – így az alkalmazás beépített
; frissítője admin jog nélkül felül tudja írni a fájlokat.

#ifndef AppVer
  #define AppVer "0.0.0"
#endif
#ifndef SrcDir
  #define SrcDir "..\app-dist"
#endif
#ifndef OutDir
  #define OutDir "..\"
#endif

#define AppName "LabelAnalyzer"
#define AppExe  "LabelAnalyzer.exe"

[Setup]
; Az AppId-t SOHA ne változtasd meg – ez alapján ismeri fel a telepítő a korábbi verziót (frissítés/eltávolítás).
AppId={{6F4C2B1E-9A3D-4E7B-8C25-1D0A7E5B3F91}
AppName={#AppName}
AppVersion={#AppVer}
AppVerName={#AppName} {#AppVer}
AppPublisher=MrFlow
AppPublisherURL=https://github.com/MrFlowProduction/LabelAnalyzer
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutDir}
OutputBaseFilename={#AppName}-windows-setup-{#AppVer}
SetupIconFile=..\app.ico
UninstallDisplayIcon={app}\{#AppExe}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Languages]
Name: "hungarian"; MessagesFile: "compiler:Languages\Hungarian.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "{#SrcDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExe}"; WorkingDir: "{app}"
Name: "{group}\{#AppName} (hibakeresés)"; Filename: "{app}\debug.bat"; WorkingDir: "{app}"
Name: "{group}\{cm:UninstallProgram,{#AppName}}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExe}"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#AppExe}"; Description: "{cm:LaunchProgram,{#AppName}}"; WorkingDir: "{app}"; Flags: nowait postinstall skipifsilent

; Megjegyzés: a felhasználói adatok (~\.labelanalyzer – projektek, beállítások, API kulcsok)
; eltávolításkor szándékosan megmaradnak.
