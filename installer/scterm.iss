; Smartchat Term (SCterm) Windows installer script (Inno Setup 6)
; Build with: installer\build-installer.ps1
; Keep the historical AppId so 0.4.x/0.5.x users can upgrade in place. The
; install directory, executable and setup asset now use the Scterm name.

#ifndef MyAppVersion
  #define MyAppVersion "0.1.0"
#endif

#define MyAppName "SCterm"
#define MyAppDirName "Scterm"
#define MyAppPublisher "Smartchat Studio"
#define MyAppURL "https://github.com/liamliu1986/scterm"
#define MyAppExeName "Scterm.exe"
#define MyLegacyAppExeName "Lshell.exe"

[Setup]
AppId={{8F3D6B2A-4C7E-4B1A-9E2D-7A5C1B3F6D90}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}
VersionInfoVersion={#MyAppVersion}.0
VersionInfoCompany={#MyAppPublisher}
VersionInfoDescription={#MyAppName} Setup
VersionInfoProductName={#MyAppName}
VersionInfoProductVersion={#MyAppVersion}
DefaultDirName={autopf}\{#MyAppDirName}
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
OutputDir=..\dist
OutputBaseFilename=Scterm-Setup-{#MyAppVersion}
SetupIconFile=scterm.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
UninstallDisplayName={#MyAppName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes
RestartApplications=no
SetupLogging=yes

[Languages]
Name: "chinesesimplified"; MessagesFile: "ChineseSimplified.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "..\build\app-image\Scterm\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[InstallDelete]
; Remove the previous application image before laying down the renamed one.
; Inno may reuse the recorded Lshell install directory for an in-place upgrade,
; so {app} is not necessarily Programs\Scterm.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"
; Remove old display-name shortcuts and the previous executable after upgrading.
Type: files; Name: "{autoprograms}\Lshell\Lshell.lnk"
Type: files; Name: "{autoprograms}\Lshell.lnk"
Type: files; Name: "{autodesktop}\Lshell.lnk"
Type: files; Name: "{autoprograms}\Smartchat Term\Lshell.lnk"
Type: files; Name: "{autoprograms}\Smartchat Term\Smartchat Term.lnk"
Type: files; Name: "{autodesktop}\Smartchat Term.lnk"
Type: dirifempty; Name: "{autoprograms}\Lshell"
Type: dirifempty; Name: "{autoprograms}\Smartchat Term"
Type: files; Name: "{app}\Lshell.exe"

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\app"
