; Inno Setup script for Proyecta PC. Built by CI:
;   iscc /DAppVersion=0.7.0 /DSourceExe=..\..\publish\ProyectaPC.exe /DSunshineInstaller=..\..\sunshine-installer.msi ProyectaPC.iss
; Installs for the whole PC (one administrator prompt) and, when CI passes SunshineInstaller,
; also installs and configures Sunshine silently, so people install one program and never see it.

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
DefaultDirName={autopf}\Proyecta
DefaultGroupName=Proyecta
DisableProgramGroupPage=yes
; Versions up to 0.5 installed per user; never reuse that folder
UsePreviousAppDir=no
PrivilegesRequired=admin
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
Source: "..\..\LICENSE.txt"; DestDir: "{app}\licencias"; DestName: "GPL-3.0.txt"; Flags: ignoreversion
Source: "TERCEROS.txt"; DestDir: "{app}\licencias"; Flags: ignoreversion
#ifdef VddDir
; The TV as a second screen: installed only when someone asks for it in Proyecta PC
Source: "{#VddDir}\*"; DestDir: "{app}\vdd"; Flags: ignoreversion
#endif
#ifdef SunshineInstaller
Source: "{#SunshineInstaller}"; DestDir: "{tmp}"; DestName: "sunshine-installer.msi"; Flags: deleteafterinstall; Check: WillInstallSunshine
#endif

[Icons]
Name: "{group}\Proyecta"; Filename: "{app}\ProyectaPC.exe"
Name: "{autodesktop}\Proyecta"; Filename: "{app}\ProyectaPC.exe"; Tasks: desktopicon

[Registry]
Root: HKA; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Proyecta"; \
    ValueData: """{app}\ProyectaPC.exe"""; Flags: uninsdeletevalue; Tasks: autostart

[Run]
#ifdef SunshineInstaller
Filename: "msiexec.exe"; Parameters: "/i ""{tmp}\sunshine-installer.msi"" /qn /norestart"; StatusMsg: "Instalando el motor de transmisión…"; \
    Flags: waituntilterminated runhidden; Check: WillInstallSunshine; AfterInstall: RememberSunshineIsOurs
Filename: "{app}\ProyectaPC.exe"; Parameters: "--installer-setup {code:OriginalUserSid}"; StatusMsg: "Preparando la transmisión…"; \
    Flags: waituntilterminated runhidden; Check: WillInstallSunshine
#endif
; Only administrators and the user who installed may read Proyecta's Sunshine account (0.6 and
; 0.7 let every user of the PC read it); runs on updates too
Filename: "{app}\ProyectaPC.exe"; Parameters: "--installer-secure {code:OriginalUserSid}"; \
    Flags: waituntilterminated runhidden
Filename: "{app}\ProyectaPC.exe"; Description: "{cm:LaunchProgram,Proyecta}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[Code]
const
  OwnKey = 'Software\Proyecta';
  OldUninstallKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{6F5B1E2A-9C1D-4D7E-9B53-2C7A0E5F4A11}_is1';

var
  SunshineWasThere: Boolean;
  OriginalSid: String;

function SunshineExe(): String;
begin
  // The same places Proyecta PC looks in (SunshineManager.FindExecutable)
  Result := ExpandConstant('{commonpf64}\Sunshine\sunshine.exe');
  if not FileExists(Result) and FileExists(ExpandConstant('{commonpf32}\Sunshine\sunshine.exe')) then
    Result := ExpandConstant('{commonpf32}\Sunshine\sunshine.exe');
end;

function InitializeSetup(): Boolean;
var
  Uninstaller: String;
  Code: Integer;
begin
  // A Sunshine installed before Proyecta belongs to someone: use it, never replace or remove it
  SunshineWasThere := FileExists(SunshineExe());

  // Remove a per-user install of Proyecta 0.5 or older, so there are not two copies
  if RegQueryStringValue(HKCU, OldUninstallKey, 'UninstallString', Uninstaller) then
  begin
    Uninstaller := RemoveQuotes(Uninstaller);
    if Pos(LowerCase(ExpandConstant('{localappdata}')), LowerCase(Uninstaller)) = 1 then
      Exec(Uninstaller, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, Code);
  end;
  Result := True;
end;

// The SID of the Windows user who started Setup (before the administrator prompt), or ''
function OriginalUserSid(Param: String): String;
var
  Code, P: Integer;
  F: String;
  Lines: AnsiString;
begin
  if OriginalSid = '' then
  begin
    OriginalSid := '-';
    F := ExpandConstant('{tmp}\sid.txt');
    if ExecAsOriginalUser(ExpandConstant('{cmd}'), '/C whoami /user /fo csv /nh > "' + F + '"', '',
        SW_HIDE, ewWaitUntilTerminated, Code) and LoadStringFromFile(F, Lines) then
    begin
      P := Pos('"S-1-', Lines);
      if P > 0 then
      begin
        OriginalSid := Copy(String(Lines), P + 1, Length(Lines));
        P := Pos('"', OriginalSid);
        if P > 0 then
          OriginalSid := Copy(OriginalSid, 1, P - 1)
        else
          OriginalSid := '-';
      end;
    end;
  end;
  if OriginalSid = '-' then
    Result := ''
  else
    Result := OriginalSid;
end;

function WillInstallSunshine(): Boolean;
begin
  // The bundled Sunshine is the x64 one; an ARM PC gets the ARM one from the app's
  // "Instalar Sunshine" button instead
  Result := (not SunshineWasThere) and not IsArm64();
end;

procedure RememberSunshineIsOurs();
begin
  if FileExists(SunshineExe()) then
    RegWriteDWordValue(HKLM64, OwnKey, 'OwnsSunshine', 1);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Owns: Cardinal;
  Code: Integer;
begin
  if CurUninstallStep = usUninstall then
  begin
    if RegQueryDWordValue(HKLM64, OwnKey, 'OwnsSunshine', Owns) and (Owns = 1) then
      // Also uninstalls the Sunshine this installer put there, and deletes its settings
      Exec(ExpandConstant('{app}\ProyectaPC.exe'), '--installer-uninstall remove-sunshine', '', SW_HIDE, ewWaitUntilTerminated, Code)
    else
      Exec(ExpandConstant('{app}\ProyectaPC.exe'), '--installer-uninstall', '', SW_HIDE, ewWaitUntilTerminated, Code);
    RegDeleteKeyIncludingSubkeys(HKLM64, OwnKey);
  end;
end;
