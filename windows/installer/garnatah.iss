; Garnatah for Windows - installer (Inno Setup 6).
; Built by build-windows.ps1, which passes /DAppVersion=x.y.z and /DSourceDir=<publish folder>.
; Installs for the current user only (no administrator prompt) into %LOCALAPPDATA%\Programs\Garnatah.

#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#ifndef SourceDir
  #define SourceDir "..\bin\Release\net48"
#endif

[Setup]
AppId={{6E1C8B2A-4F7D-4C1B-9E2A-6A7D3B9F1C55}
AppName=Garnatah
AppVersion={#AppVersion}
AppVerName=Garnatah {#AppVersion}
AppPublisher=Garnatah
AppPublisherURL=https://garnatah.site
AppSupportURL=https://garnatah.site
DefaultDirName={localappdata}\Programs\Garnatah
DefaultGroupName=Garnatah
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
OutputDir=..\dist
OutputBaseFilename=Garnatah-Setup-{#AppVersion}
SetupIconFile=..\garnatah.ico
UninstallDisplayIcon={app}\Garnatah.exe
UninstallDisplayName=Garnatah
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=no
MinVersion=10.0
ArchitecturesInstallIn64BitMode=x64compatible

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"

[Files]
; Everything dotnet build put in the output folder: Garnatah.exe, its .config, the WebView2 DLLs
; and the x86/x64/arm64 WebView2Loader.dll subfolders.
Source: "{#SourceDir}\*"; Excludes: "*.pdb,*.xml"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Garnatah"; Filename: "{app}\Garnatah.exe"; Comment: "Your private cloud drive"
Name: "{autodesktop}\Garnatah"; Filename: "{app}\Garnatah.exe"; Tasks: desktopicon

[Run]
; Normal install: offer to start Garnatah at the end.
Filename: "{app}\Garnatah.exe"; Description: "Start Garnatah"; Flags: nowait postinstall skipifsilent
; Silent update started by the app itself (/RELAUNCH=1): start it again when done.
Filename: "{app}\Garnatah.exe"; Flags: nowait; Check: ShouldRelaunch

[UninstallDelete]
; Sign-in data and window position (only removed on uninstall, never on update).
Type: filesandordirs; Name: "{localappdata}\Garnatah"

[Code]
function ShouldRelaunch: Boolean;
begin
  Result := ExpandConstant('{param:RELAUNCH|0}') = '1';
end;

// Garnatah shows the site through Microsoft Edge WebView2, which Windows 10/11 normally already have.
function WebView2Installed: Boolean;
var v: String;
begin
  Result :=
    RegQueryStringValue(HKLM, 'SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}', 'pv', v) or
    RegQueryStringValue(HKLM, 'SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}', 'pv', v) or
    RegQueryStringValue(HKCU, 'Software\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}', 'pv', v);
  if Result then Result := (v <> '') and (v <> '0.0.0.0');
end;

procedure CurStepChanged(CurStep: TSetupStep);
var code: Integer;
begin
  if (CurStep = ssPostInstall) and (not WizardSilent) and (not WebView2Installed) then
    if MsgBox('Garnatah needs the Microsoft Edge WebView2 Runtime, which seems to be missing on this PC.' + #13#10#13#10 +
              'Open the Microsoft download page now?', mbConfirmation, MB_YESNO) = IDYES then
      ShellExec('open', 'https://developer.microsoft.com/microsoft-edge/webview2/', '', '', SW_SHOWNORMAL, ewNoWait, code);
end;
