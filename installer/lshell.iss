; Smartchat Term (SCterm) Windows installer script (Inno Setup 6)
; Build with: installer\build-installer.ps1
; Compatibility note: AppId, Lshell.exe and Lshell-Setup-* asset names stay stable
; so 0.4.x users can upgrade in place and the built-in updater keeps working.

#ifndef MyAppVersion
  #define MyAppVersion "0.1.0"
#endif

#define MyAppName "Smartchat Term"
; Keep the historical installation folder for in-place upgrades from 0.4.x.
#define MyAppDirName "Lshell"
#define MyAppPublisher "Smartchat Studio"
#define MyAppURL "https://github.com/liamliu1986/lshell"
#define MyAppExeName "Lshell.exe"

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
OutputBaseFilename=Lshell-Setup-{#MyAppVersion}
SetupIconFile=lshell.ico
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
Source: "..\build\app-image\Lshell\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[InstallDelete]
; Remove only the legacy display-name shortcuts created by 0.4.x; AppId and install directory stay compatible.
Type: files; Name: "{autoprograms}\Lshell\Lshell.lnk"
Type: files; Name: "{autoprograms}\Lshell.lnk"
Type: files; Name: "{autodesktop}\Lshell.lnk"
Type: dirifempty; Name: "{autoprograms}\Lshell"

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\app"
