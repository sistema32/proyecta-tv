; Inno Setup script for Proyecta PC. Built by CI:
;   iscc /DAppVersion=0.2.0 /DSourceExe=..\..\publish\ProyectaPC.exe ProyectaPC.iss
; Installs for the current user only, so no administrator prompt is needed to install.

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef SourceExe
  #define SourceExe "..\..\publish\ProyectaPC.exe"
#endif

[Setup]
AppId={{6F5B1E2A-9C1D-4D7E-9B53-2C7A0E5F4A11}
AppName=Proyecta PC
AppVersion={#AppVersion}
AppPublisher=Proyecta TV
DefaultDirName={localappdata}\Programs\Proyecta
DefaultGroupName=Proyecta
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\..\installer-out
OutputBaseFilename=ProyectaPC-Setup-{#AppVersion}
SetupIconFile=..\ProyectaPC\Assets\proyecta.ico
UninstallDisplayIcon={app}\ProyectaPC.exe
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible

[Languages]
Name: "es"; MessagesFile: "compiler:Languages\Spanish.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "autostart"; Description: "Abrir Proyecta al iniciar Windows"; GroupDescription: "Inicio:"; Flags: unchecked

[Files]
Source: "{#SourceExe}"; DestDir: "{app}"; DestName: "ProyectaPC.exe"; Flags: ignoreversion

[Icons]
Name: "{group}\Proyecta"; Filename: "{app}\ProyectaPC.exe"
Name: "{userdesktop}\Proyecta"; Filename: "{app}\ProyectaPC.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Proyecta"; \
    ValueData: """{app}\ProyectaPC.exe"""; Flags: uninsdeletevalue; Tasks: autostart

[Run]
Filename: "{app}\ProyectaPC.exe"; Description: "{cm:LaunchProgram,Proyecta}"; Flags: nowait postinstall skipifsilent
