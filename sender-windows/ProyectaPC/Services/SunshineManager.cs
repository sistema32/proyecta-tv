using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace ProyectaPC.Services;

/// <summary>A screen Sunshine can capture, as listed in its log.</summary>
public sealed record DisplayInfo(string DeviceId, string FriendlyName, string DisplayName, bool Primary, int Width, int Height)
{
    public string Label
    {
        get
        {
            var name = string.IsNullOrWhiteSpace(FriendlyName) ? DisplayName : FriendlyName;
            var number = DisplayName.Replace(@"\\.\", "", StringComparison.Ordinal);
            var size = Width > 0 ? $" · {Width}×{Height}" : "";
            return $"{name} ({number}){size}{(Primary ? " · principal" : "")}";
        }
    }
}

public enum SunshineStatus
{
    NotInstalled,
    NeedsSetup,   // installed, but Proyecta does not have working credentials yet
    NotRunning,   // installed and configured, but the service is not answering
    Ready,
}

/// <summary>
/// Keeps an unmodified Sunshine installation usable without its web UI:
/// finds and installs it, gives it credentials that only this app knows,
/// switches off remote input, locks its web UI, and approves pairing PINs through its local API.
/// </summary>
public sealed class SunshineManager
{
    /// <summary>
    /// The Windows service that runs it: Proyecta Motor's when the installer put the motor in
    /// place, otherwise an official Sunshine's.
    /// </summary>
    public static string ServiceName => MotorExecutable() != null ? MotorService : OfficialService;
    public const string MotorService = "ProyectaMotor";
    public const string OfficialService = "SunshineService";
    public const string ReleasesUrl = "https://github.com/LizardByte/Sunshine/releases/latest";

    /// <summary>
    /// The Sunshine release Proyecta was tested with; it is what "Instalar Sunshine" installs.
    /// Newer versions usually work, but Sunshine has changed its API before (v2026.906 changed
    /// PIN pairing), so update this only after testing pairing and casting with the new one.
    /// Use a stable release, never a pre-release: LizardByte deletes old pre-releases, and the
    /// Windows installer build downloads this exact one.
    /// </summary>
    public const string TestedVersion = "v2026.914.233613";
    /// <summary>
    /// Base port: the TV connects here; the API is on the next one. Proyecta Motor uses its own,
    /// so it can live next to an official Sunshine someone installed (for games, say), which
    /// keeps 47989. A second motor (two TVs, different content) uses 47889.
    /// </summary>
    public const int MotorPort = 47789;
    public const int OfficialPort = 47989;
    public static int DefaultPort => MotorExecutable() != null ? MotorPort : OfficialPort;
    private static int StreamHttpPort => DefaultPort;

    private readonly AppSettings _settings;
    private readonly int _port;
    private readonly Func<(string User, string Password)?>? _credentials;

    private string ApiBase => $"https://localhost:{_port + 1}";

    public SunshineManager(AppSettings settings)
    {
        _settings = settings;
        _port = DefaultPort;
    }

    /// <summary>Another Sunshine on this PC (see SecondScreen), on its own port and account.</summary>
    public SunshineManager(AppSettings settings, int port, Func<(string User, string Password)?> credentials)
    {
        _settings = settings;
        _port = port;
        _credentials = credentials;
    }

    // ---- Locating the installation ----

    /// <summary>Proyecta Motor (the trimmed Sunshine the installer puts in Proyecta's folder), or null.</summary>
    public static string? MotorExecutable()
    {
        var exe = Path.Combine(AppContext.BaseDirectory, "motor", "sunshine.exe");
        return File.Exists(exe) ? exe : null;
    }

    /// <summary>The Sunshine to use: Proyecta Motor, or else an official Sunshine (Proyecta PC without its installer).</summary>
    public static string? FindExecutable() => MotorExecutable() ?? OfficialExecutable();

    /// <summary>An official Sunshine installation, or null.</summary>
    public static string? OfficialExecutable()
    {
        var candidates = new[]
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Sunshine", "sunshine.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Sunshine", "sunshine.exe"),
        };
        return candidates.FirstOrDefault(File.Exists);
    }

    public static string? ConfigFile()
    {
        var exe = FindExecutable();
        return exe == null ? null : Path.Combine(Path.GetDirectoryName(exe)!, "config", "sunshine.conf");
    }

    // ---- Status ----

    public async Task<SunshineStatus> GetStatusAsync()
    {
        if (FindExecutable() == null)
        {
            return SunshineStatus.NotInstalled;
        }
        var creds = Credentials();
        if (!await IsPortOpenAsync(StreamHttpPort))
        {
            return creds == null ? SunshineStatus.NeedsSetup : SunshineStatus.NotRunning;
        }
        if (creds == null)
        {
            return SunshineStatus.NeedsSetup;
        }
        return await CredentialsWorkAsync() ? SunshineStatus.Ready : SunshineStatus.NeedsSetup;
    }

    /// <summary>
    /// The Sunshine account to use: the one for this whole PC (set by the installer or by the last
    /// Configurar), else the one this Windows user set up with an older version.
    /// </summary>
    private (string User, string Password)? Credentials()
    {
        if (_credentials != null)
        {
            return _credentials();
        }
        var machine = MachineCredentials.Load();
        if (machine != null)
        {
            return machine;
        }
        var password = _settings.GetSunshinePassword();
        return string.IsNullOrEmpty(_settings.SunshineUser) || password == null
            ? null
            : (_settings.SunshineUser, password);
    }

    private static async Task<bool> IsPortOpenAsync(int port)
    {
        try
        {
            using var client = new TcpClient();
            var connect = client.ConnectAsync(IPAddress.Loopback, port);
            return await Task.WhenAny(connect, Task.Delay(1500)) == connect && client.Connected;
        }
        catch (SocketException)
        {
            return false;
        }
    }

    private async Task<bool> CredentialsWorkAsync()
    {
        try
        {
            using var http = CreateApiClient();
            using var resp = await http.GetAsync(ApiBase + "/api/pin");
            return resp.StatusCode == HttpStatusCode.OK;
        }
        catch (HttpRequestException)
        {
            return false;
        }
        catch (TaskCanceledException)
        {
            return false;
        }
    }

    // ---- Installing ----

    /// <summary>
    /// Downloads the latest official Windows installer from LizardByte's GitHub
    /// releases and runs it. The installer shows its own windows and asks for
    /// administrator rights.
    /// </summary>
    public static async Task InstallAsync(IProgress<string> progress, CancellationToken ct)
    {
        using var http = new HttpClient();
        http.DefaultRequestHeaders.UserAgent.ParseAdd("ProyectaPC/0.1");

        var arm = RuntimeInformation.OSArchitecture == Architecture.Arm64;
        // The tested release by its direct link: no GitHub API call, whose limit (60 an hour
        // per address) a school behind one public IP can reach
        var (tag, fileName, url) = (TestedVersion, TestedInstaller(arm), TestedInstallerUrl(arm));
        var target = Path.Combine(Path.GetTempPath(), fileName);
        progress.Report($"Descargando Sunshine {tag}…");
        try
        {
            await DownloadAsync(http, url, target, ct);
        }
        catch (HttpRequestException)
        {
            // The tested release was removed: fall back to the latest stable one
            progress.Report("Buscando la última versión de Sunshine…");
            var release = await http.GetFromJsonAsync<GithubRelease>(
                              "https://api.github.com/repos/LizardByte/Sunshine/releases/latest", ct)
                          ?? throw new InvalidOperationException("No se pudo leer la versión de Sunshine a instalar.");
            var name = PickInstaller(release.Assets.Select(a => a.Name), arm);
            var asset = release.Assets.FirstOrDefault(a => a.Name == name)
                        ?? throw new InvalidOperationException(
                            "No se encontró el instalador de Windows en la versión " + release.TagName + ".");
            target = Path.Combine(Path.GetTempPath(), asset.Name);
            progress.Report($"Descargando Sunshine {release.TagName}…");
            await DownloadAsync(http, asset.DownloadUrl, target, ct);
        }

        progress.Report("Instalando Sunshine (acepta el permiso de administrador)…");
        using var proc = Process.Start(new ProcessStartInfo(target) { UseShellExecute = true })
                         ?? throw new InvalidOperationException("No se pudo abrir el instalador.");
        await proc.WaitForExitAsync(ct);
        if (FindExecutable() == null)
        {
            throw new InvalidOperationException("La instalación de Sunshine no se completó.");
        }
    }

    /// <summary>The installer file of <see cref="TestedVersion"/> for this processor.</summary>
    public static string TestedInstaller(bool arm64) =>
        arm64 ? "Sunshine-Windows-ARM64-installer.msi" : "Sunshine-Windows-AMD64-installer.msi";

    public static string TestedInstallerUrl(bool arm64) =>
        $"https://github.com/LizardByte/Sunshine/releases/download/{TestedVersion}/{TestedInstaller(arm64)}";

    private static async Task DownloadAsync(HttpClient http, string url, string target, CancellationToken ct)
    {
        await using var src = await http.GetStreamAsync(url, ct);
        await using var dst = File.Create(target);
        await src.CopyToAsync(dst, ct);
    }

    /// <summary>
    /// The Windows installer among a Sunshine release's files: the MSI that newer releases ship
    /// (Sunshine-Windows-AMD64-installer.msi) or the .exe of older ones, for this PC's processor.
    /// </summary>
    public static string? PickInstaller(IEnumerable<string> names, bool arm64)
    {
        var installers = names.Where(n => n.Contains("windows", StringComparison.OrdinalIgnoreCase)
                                          && (n.EndsWith("installer.msi", StringComparison.OrdinalIgnoreCase)
                                              || n.EndsWith("installer.exe", StringComparison.OrdinalIgnoreCase)))
                              .ToList();
        var mine = arm64 ? "arm64" : "amd64";
        var other = arm64 ? "amd64" : "arm64";
        return installers.FirstOrDefault(n => n.Contains(mine, StringComparison.OrdinalIgnoreCase))
               // Releases without the processor in the name are x64
               ?? installers.FirstOrDefault(n => !n.Contains(other, StringComparison.OrdinalIgnoreCase))
               ?? installers.FirstOrDefault();
    }

    private sealed class GithubRelease
    {
        [JsonPropertyName("tag_name")] public string TagName { get; set; } = "";
        [JsonPropertyName("assets")] public List<GithubAsset> Assets { get; set; } = new();
    }

    private sealed class GithubAsset
    {
        [JsonPropertyName("name")] public string Name { get; set; } = "";
        [JsonPropertyName("browser_download_url")] public string DownloadUrl { get; set; } = "";
    }

    // ---- One-time setup ----

    /// <summary>
    /// Generates credentials only this app knows, saves them for the current
    /// user, and relaunches this app elevated with --setup to apply them,
    /// because Sunshine's files live under Program Files.
    /// </summary>
    /// <summary>
    /// Runs this app again as administrator with the given arguments (see App.OnStartup) and
    /// returns its exit code, or -1 if the administrator prompt was declined.
    /// </summary>
    public static async Task<int> RunElevatedAsync(params string[] args)
    {
        var self = Environment.ProcessPath ?? throw new InvalidOperationException("Ruta de la app desconocida");
        var psi = new ProcessStartInfo(self)
        {
            UseShellExecute = true,
            Verb = "runas",
            WindowStyle = ProcessWindowStyle.Hidden,
        };
        foreach (var a in args)
        {
            psi.ArgumentList.Add(a);
        }
        try
        {
            using var proc = Process.Start(psi);
            if (proc == null)
            {
                return -1;
            }
            await proc.WaitForExitAsync();
            return proc.ExitCode;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // The user declined the administrator prompt
            return -1;
        }
    }

    public async Task<bool> RunSetupElevatedAsync()
    {
        var user = "proyecta";
        var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

        // This Windows user may use the account afterwards, even without administrator rights
        var code = await RunElevatedAsync("--setup", user, password,
            _settings.AllowRemoteInput ? "input-on" : "input-off",
            System.Security.Principal.WindowsIdentity.GetCurrent().User?.Value ?? "");
        if (code != 0)
        {
            return false;
        }

        _settings.SunshineUser = user;
        _settings.SetSunshinePassword(password);
        _settings.Save();

        // Give the service a moment to come back up
        for (var i = 0; i < 20 && !await IsPortOpenAsync(StreamHttpPort); i++)
        {
            await Task.Delay(500);
        }
        return true;
    }

    /// <summary>
    /// Runs inside the elevated "--setup" process. Returns a process exit code.
    /// </summary>
    public static int ApplySetup(string user, string password, bool allowInput, string? allow)
    {
        var exe = FindExecutable();
        var config = ConfigFile();
        if (exe == null || config == null)
        {
            return 2;
        }

        RunHidden("sc.exe", $"stop {ServiceName}", wait: true);
        WaitForServiceState("STOPPED", TimeSpan.FromSeconds(15));

        // Sunshine stores these in its state file; only the password hash is saved.
        var creds = RunHidden(exe, null, wait: true, args: new[] { "--creds", user, password });
        if (creds != 0)
        {
            RunHidden("sc.exe", $"start {ServiceName}", wait: true);
            return 3;
        }

        var inputValue = allowInput ? "enabled" : "disabled";
        UpdateConfig(config, new Dictionary<string, string>
        {
            // Presentations: the TV only shows the screen, it does not control the PC
            ["keyboard"] = inputValue,
            ["mouse"] = inputValue,
            ["controller"] = inputValue,
            ["sunshine_name"] = Environment.MachineName,
            // Sunshine's web UI cannot be switched off (Proyecta needs its local API to approve PINs),
            // so it is locked down instead: reachable only from this PC, and its password is random
            // and known only to Proyecta, so nobody can sign in to it.
            ["origin_web_ui_allowed"] = "pc",
            // Proyecta is the only window people see: no Sunshine icon next to the clock
            ["system_tray"] = "disabled",
        });

        AddFirewallRules(exe);
        MachineCredentials.Save(user, password, string.IsNullOrEmpty(allow) ? null : allow);

        RunHidden("sc.exe", $"start {ServiceName}", wait: true);
        return 0;
    }

    /// <summary>
    /// Runs inside Proyecta's installer (already elevated) right after it installed Sunshine:
    /// the same setup as the Configurar button, with a new random password, so nobody has to
    /// press anything. Returns a process exit code.
    /// </summary>
    public static int InstallerSetup(string? allow)
    {
        // The service may still be starting after Sunshine's own installer
        for (var i = 0; i < 30 && FindExecutable() == null; i++)
        {
            Thread.Sleep(500);
        }
        var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
        return ApplySetup("proyecta", password, allowInput: false, allow);
    }

    /// <summary>
    /// Runs inside Proyecta's uninstaller (elevated): removes Proyecta's firewall rules and the
    /// PC-wide Sunshine password. The installer removes Sunshine itself if it was the one that
    /// installed it.
    /// </summary>
    public static int UninstallCleanup(bool removeSunshine)
    {
        foreach (var name in new[] { FirewallRuleSunshine, FirewallRuleDiscovery })
        {
            RunHidden("netsh.exe", null, wait: true, args: new[] { "advfirewall", "firewall", "delete", "rule", $"name={name}" });
        }
        MachineCredentials.Delete();
        // The virtual monitor, if Proyecta installed it
        try
        {
            VirtualDisplay.Uninstall(evenIfNotOurs: false);
        }
        catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or IOException or UnauthorizedAccessException)
        {
            // Not worth failing the uninstall over
        }
        // Proyecta Motor: its service goes before the uninstaller removes its files
        if (MotorExecutable() != null)
        {
            RunHidden("sc.exe", $"stop {MotorService}", wait: true);
            WaitForServiceState("STOPPED", TimeSpan.FromSeconds(15));
            RunHidden("sc.exe", $"delete {MotorService}", wait: true);
        }
        if (!removeSunshine)
        {
            return 0;
        }
        RemoveOfficialSunshine();
        return 0;
    }

    /// <summary>Uninstalls the official Sunshine (one Proyecta installed) and deletes its folder.</summary>
    private static void RemoveOfficialSunshine()
    {
        var exe = OfficialExecutable();
        var product = SunshineProductCode();
        if (product != null)
        {
            RunHidden("msiexec.exe", null, wait: true, args: new[] { "/x", product, "/qn", "/norestart" });
        }
        // Windows Installer leaves the files Sunshine created (its settings, with Proyecta's
        // account, and its logs); they were Proyecta's, so they go too
        if (exe != null)
        {
            try
            {
                Directory.Delete(Path.GetDirectoryName(exe)!, recursive: true);
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
            {
                // A log still open: harmless
            }
        }
    }

    private const string OwnKey = @"Software\Proyecta";

    /// <summary>
    /// Runs inside Proyecta's installer (elevated), on every install and update: puts Proyecta
    /// Motor to work. Settings and firewall; then, coming from 0.6 or 0.7, the identity and the
    /// paired TVs of the official Sunshine Proyecta had installed (so no TV asks for a PIN again),
    /// and that Sunshine goes; then its own service, which starts with Windows. An official
    /// Sunshine that was already there before Proyecta is left alone: the motor uses other ports.
    /// Returns a process exit code.
    /// </summary>
    public static int InstallMotor(string? allow)
    {
        var exe = MotorExecutable();
        if (exe == null)
        {
            return 2;
        }
        var dir = Path.GetDirectoryName(exe)!;
        var configDir = Path.Combine(dir, "config");
        var config = Path.Combine(configDir, "sunshine.conf");
        Directory.CreateDirectory(Path.Combine(configDir, "credentials"));
        RunHidden("sc.exe", $"stop {MotorService}", wait: true);
        WaitForServiceState("STOPPED", TimeSpan.FromSeconds(15));

        bool ours;
        using (var key = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(OwnKey))
        {
            ours = key?.GetValue("OwnsSunshine") is int owns && owns == 1;
        }
        var official = OfficialExecutable();
        var migrated = false;
        if (ours && official != null && !File.Exists(Path.Combine(configDir, "sunshine_state.json")))
        {
            RunHidden("sc.exe", $"stop {OfficialService}", wait: true);
            Thread.Sleep(3000);
            migrated = CopyIdentity(Path.Combine(Path.GetDirectoryName(official)!, "config"), configDir);
        }

        // Only the keys Proyecta sets; anything already chosen (screen, input) stays
        var defaults = new Dictionary<string, string>
        {
            ["port"] = MotorPort.ToString(System.Globalization.CultureInfo.InvariantCulture),
            ["sunshine_name"] = Environment.MachineName,
            ["origin_web_ui_allowed"] = "pc",
            ["keyboard"] = "disabled",
            ["mouse"] = "disabled",
            ["controller"] = "disabled",
            ["upnp"] = "disabled",
        };
        UpdateConfig(config, MotorSettings(File.Exists(config) ? File.ReadAllText(config) : "", defaults));
        AddFirewallRules(exe);

        var service = Path.Combine(dir, "tools", "sunshinesvc.exe");
        var (exists, _) = RunCapture("sc.exe", "query", MotorService);
        RunHidden("sc.exe", null, wait: true, args: new[]
        {
            exists == 0 ? "config" : "create", MotorService, "binPath=", $"\"{service}\"", "start=", "auto",
            "DisplayName=", "Proyecta Motor",
        });
        RunHidden("sc.exe", null, wait: true, args: new[]
            { "description", MotorService, "Transmite la pantalla a Proyecta TV (Sunshine recortado para Proyecta)." });
        RunHidden("sc.exe", null, wait: true, args: new[]
            { "failure", MotorService, "reset=", "86400", "actions=", "restart/5000/restart/5000/restart/30000" });

        if (ours && official != null)
        {
            RemoveOfficialSunshine();
            using var key = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(OwnKey, writable: true);
            key?.DeleteValue("OwnsSunshine", throwOnMissingValue: false);
        }

        // A new account the first time (the migrated state keeps the old one, which Proyecta knows)
        if (!migrated && MachineCredentials.Load() == null)
        {
            var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
            return ApplySetup("proyecta", password, allowInput: false, allow);
        }
        MachineCredentials.Allow(allow);
        RunHidden("sc.exe", $"start {MotorService}", wait: true);
        return 0;
    }

    /// <summary>The settings to write: Proyecta's defaults for the keys the file does not set yet.</summary>
    internal static Dictionary<string, string> MotorSettings(string existing, IReadOnlyDictionary<string, string> defaults)
    {
        var present = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var line in existing.Split('\n'))
        {
            var eq = line.IndexOf('=');
            if (eq > 0 && !line.TrimStart().StartsWith('#'))
            {
                present.Add(line[..eq].Trim());
            }
        }
        var result = defaults.Where(kv => !present.Contains(kv.Key)).ToDictionary(kv => kv.Key, kv => kv.Value);
        // The motor's port is not a choice: always its own
        result["port"] = defaults["port"];
        return result;
    }

    /// <summary>
    /// Copies the official Sunshine's identity (key and certificate), paired TVs and account, and
    /// the screen it was set to show. True if the paired state was there to copy.
    /// </summary>
    private static bool CopyIdentity(string fromConfig, string toConfig)
    {
        var state = Path.Combine(fromConfig, "sunshine_state.json");
        if (!File.Exists(state))
        {
            return false;
        }
        File.Copy(state, Path.Combine(toConfig, "sunshine_state.json"), overwrite: true);
        var credentials = Path.Combine(fromConfig, "credentials");
        if (Directory.Exists(credentials))
        {
            foreach (var file in Directory.GetFiles(credentials))
            {
                File.Copy(file, Path.Combine(toConfig, "credentials", Path.GetFileName(file)), overwrite: true);
            }
        }
        var oldConf = Path.Combine(fromConfig, "sunshine.conf");
        if (File.Exists(oldConf))
        {
            var keep = new[] { "output_name", "dd_configuration_option", "dd_resolution_option", "keyboard", "mouse", "controller" };
            var values = new Dictionary<string, string>();
            foreach (var line in File.ReadAllLines(oldConf))
            {
                var eq = line.IndexOf('=');
                if (eq > 0 && keep.Contains(line[..eq].Trim(), StringComparer.OrdinalIgnoreCase))
                {
                    values[line[..eq].Trim()] = line[(eq + 1)..].Trim();
                }
            }
            UpdateConfig(Path.Combine(toConfig, "sunshine.conf"), values);
        }
        return true;
    }

    /// <summary>The Windows Installer product code of the installed Sunshine, if it came from its MSI.</summary>
    private static string? SunshineProductCode()
    {
        using var root = Microsoft.Win32.RegistryKey.OpenBaseKey(Microsoft.Win32.RegistryHive.LocalMachine,
                Microsoft.Win32.RegistryView.Registry64)
            .OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall");
        if (root == null)
        {
            return null;
        }
        foreach (var name in root.GetSubKeyNames())
        {
            using var key = root.OpenSubKey(name);
            if (name.StartsWith('{')
                && key?.GetValue("DisplayName") is string display
                && display.StartsWith("Sunshine", StringComparison.OrdinalIgnoreCase)
                && key.GetValue("WindowsInstaller") is int msi && msi == 1)
            {
                return name;
            }
        }
        return null;
    }

    public const string FirewallRuleSunshine = "Proyecta - Sunshine";
    public const string FirewallRuleDiscovery = "Proyecta - búsqueda de TVs";

    /// <summary>
    /// Lets the TVs on the local network reach Sunshine, and lets this app receive the mDNS
    /// answers it uses to find TVs. Limited to the local subnet. Runs elevated.
    /// </summary>
    private static void AddFirewallRules(string sunshineExe)
    {
        foreach (var name in new[] { FirewallRuleSunshine, FirewallRuleDiscovery })
        {
            RunHidden("netsh.exe", null, wait: true, args: new[] { "advfirewall", "firewall", "delete", "rule", $"name={name}" });
        }
        RunHidden("netsh.exe", null, wait: true, args: new[]
        {
            "advfirewall", "firewall", "add", "rule", $"name={FirewallRuleSunshine}", "dir=in", "action=allow",
            $"program={sunshineExe}", "remoteip=localsubnet", "profile=any", "enable=yes",
        });
        var self = Environment.ProcessPath;
        if (self != null)
        {
            RunHidden("netsh.exe", null, wait: true, args: new[]
            {
                "advfirewall", "firewall", "add", "rule", $"name={FirewallRuleDiscovery}", "dir=in", "action=allow",
                $"program={self}", "protocol=udp", "localport=5353", "remoteip=localsubnet", "profile=any", "enable=yes",
            });
        }
    }

    /// <summary>True if Proyecta's firewall rule for Sunshine exists.</summary>
    public static bool FirewallRulePresent()
    {
        var (code, _) = RunCapture("netsh.exe", "advfirewall", "firewall", "show", "rule", $"name={FirewallRuleSunshine}");
        return code == 0;
    }

    /// <summary>Runs elevated: makes Windows treat the network on this adapter as private.</summary>
    public static int SetNetworkPrivate(int interfaceIndex)
    {
        var (code, _) = RunCapture("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            $"Set-NetConnectionProfile -InterfaceIndex {interfaceIndex} -NetworkCategory Private");
        return code;
    }

    /// <summary>Runs elevated: chooses the screen Sunshine shows ("" for the main one) and restarts it.</summary>
    public static int SetDisplay(string deviceId, bool extend = false)
    {
        var config = ConfigFile();
        if (config == null)
        {
            return 2;
        }
        RunHidden("sc.exe", $"stop {ServiceName}", wait: true);
        WaitForServiceState("STOPPED", TimeSpan.FromSeconds(15));
        UpdateConfig(config, new Dictionary<string, string>
        {
            ["output_name"] = deviceId,
            // Extending: Sunshine switches the virtual monitor on (at the TV's resolution) when a
            // stream starts and off when it ends. Showing a real screen needs none of that.
            ["dd_configuration_option"] = extend ? "ensure_active" : "disabled",
            ["dd_resolution_option"] = "auto",
        });
        RunHidden("sc.exe", $"start {ServiceName}", wait: true);
        return 0;
    }

    /// <summary>The screen chosen in sunshine.conf, or "" for Sunshine's default.</summary>
    public static string ConfiguredDisplay() => ConfigValue("output_name");

    /// <summary>A value from sunshine.conf, or "" when it is not set or cannot be read.</summary>
    private static string ConfigValue(string name)
    {
        var config = ConfigFile();
        if (config == null || !File.Exists(config))
        {
            return "";
        }
        try
        {
            foreach (var line in File.ReadAllLines(config))
            {
                var eq = line.IndexOf('=');
                if (eq > 0 && !line.TrimStart().StartsWith('#')
                    && line[..eq].Trim().Equals(name, StringComparison.OrdinalIgnoreCase))
                {
                    return line[(eq + 1)..].Trim();
                }
            }
        }
        catch (IOException)
        {
        }
        catch (UnauthorizedAccessException)
        {
        }
        return "";
    }

    /// <summary>
    /// Lists the screens Sunshine can show. Sunshine writes them to its log when it starts
    /// ("Currently available display devices:" followed by JSON); only active screens are returned.
    /// </summary>
    public async Task<List<DisplayInfo>> GetDisplaysAsync(CancellationToken ct = default)
    {
        using var http = CreateApiClient();
        var log = await http.GetStringAsync(ApiBase + "/api/logs", ct);
        return ParseDisplays(log);
    }

    /// <summary>
    /// The device id Sunshine gives the virtual monitor (listed even while it is off), or null.
    /// </summary>
    internal static string? VirtualDisplayId(string log)
    {
        var marker = log.LastIndexOf("Currently available display devices:", StringComparison.Ordinal);
        var start = marker < 0 ? -1 : log.IndexOf('[', marker);
        var end = MatchingBracket(log, start);
        if (start < 0 || end < 0)
        {
            return null;
        }
        try
        {
            using var doc = JsonDocument.Parse(log[start..(end + 1)]);
            foreach (var d in doc.RootElement.EnumerateArray())
            {
                if (d.TryGetProperty("friendly_name", out var fn)
                    && string.Equals(fn.GetString()?.Trim(), VirtualDisplay.MonitorName, StringComparison.OrdinalIgnoreCase)
                    && d.TryGetProperty("device_id", out var id))
                {
                    return id.GetString();
                }
            }
        }
        catch (JsonException)
        {
            // Unexpected log format
        }
        return null;
    }

    public async Task<string?> GetVirtualDisplayIdAsync(CancellationToken ct = default)
    {
        using var http = CreateApiClient();
        return VirtualDisplayId(await http.GetStringAsync(ApiBase + "/api/logs", ct));
    }

    /// <summary>True when Sunshine is set to extend (stream the virtual monitor).</summary>
    public static bool ConfiguredToExtend() =>
        string.Equals(ConfigValue("dd_configuration_option"), "ensure_active", StringComparison.OrdinalIgnoreCase);

    internal static List<DisplayInfo> ParseDisplays(string log)
    {
        var result = new List<DisplayInfo>();
        var marker = log.LastIndexOf("Currently available display devices:", StringComparison.Ordinal);
        if (marker < 0)
        {
            return result;
        }
        var start = log.IndexOf('[', marker);
        var end = MatchingBracket(log, start);
        if (start < 0 || end < 0)
        {
            return result;
        }
        try
        {
            using var doc = JsonDocument.Parse(log[start..(end + 1)]);
            foreach (var d in doc.RootElement.EnumerateArray())
            {
                if (!d.TryGetProperty("info", out var info) || info.ValueKind != JsonValueKind.Object)
                {
                    continue; // not active
                }
                int w = 0, h = 0;
                if (info.TryGetProperty("resolution", out var res))
                {
                    w = res.TryGetProperty("width", out var wv) ? wv.GetInt32() : 0;
                    h = res.TryGetProperty("height", out var hv) ? hv.GetInt32() : 0;
                }
                var primary = info.TryGetProperty("primary", out var p) && p.ValueKind == JsonValueKind.True;
                result.Add(new DisplayInfo(
                    d.GetProperty("device_id").GetString() ?? "",
                    d.TryGetProperty("friendly_name", out var fn) ? fn.GetString() ?? "" : "",
                    d.TryGetProperty("display_name", out var dn) ? dn.GetString() ?? "" : "",
                    primary, w, h));
            }
        }
        catch (Exception)
        {
            // Unexpected log format: no list
        }
        return result;
    }

    private static int MatchingBracket(string s, int start)
    {
        if (start < 0)
        {
            return -1;
        }
        var depth = 0;
        var inString = false;
        for (var i = start; i < s.Length; i++)
        {
            var c = s[i];
            if (inString)
            {
                if (c == '\\')
                {
                    i++;
                }
                else if (c == '"')
                {
                    inString = false;
                }
                continue;
            }
            if (c == '"')
            {
                inString = true;
            }
            else if (c == '[')
            {
                depth++;
            }
            else if (c == ']' && --depth == 0)
            {
                return i;
            }
        }
        return -1;
    }

    /// <summary>The Sunshine service state as sc.exe reports it (RUNNING, STOPPED…), or null if missing.</summary>
    public static string? ServiceState()
    {
        var (code, output) = RunCapture("sc.exe", "query", ServiceName);
        if (code != 0)
        {
            return null;
        }
        foreach (var line in output.Split('\n'))
        {
            var t = line.Trim();
            if (t.StartsWith("STATE", StringComparison.OrdinalIgnoreCase))
            {
                return t.Split(' ', StringSplitOptions.RemoveEmptyEntries).LastOrDefault();
            }
        }
        return null;
    }

    private static (int Code, string Output) RunCapture(string file, params string[] args)
    {
        var psi = new ProcessStartInfo(file)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        foreach (var a in args)
        {
            psi.ArgumentList.Add(a);
        }
        try
        {
            using var p = Process.Start(psi);
            if (p == null)
            {
                return (-1, "");
            }
            var output = p.StandardOutput.ReadToEnd();
            p.WaitForExit(30_000);
            return (p.HasExited ? p.ExitCode : -1, output);
        }
        catch (System.ComponentModel.Win32Exception)
        {
            return (-1, "");
        }
    }

    /// <summary>True if something is listening on Sunshine's streaming port on this computer.</summary>
    public static Task<bool> IsStreamingPortOpenAsync() => IsPortOpenAsync(StreamHttpPort);

    public static Task<bool> IsLocalPortOpenAsync(int port) => IsPortOpenAsync(port);

    /// <summary>Sets "key = value" lines in sunshine.conf, keeping every other line as it is.</summary>
    internal static void UpdateConfig(string path, IReadOnlyDictionary<string, string> values)
    {
        var lines = File.Exists(path) ? File.ReadAllLines(path).ToList() : new List<string>();
        var pending = new Dictionary<string, string>(values, StringComparer.OrdinalIgnoreCase);

        for (var i = 0; i < lines.Count; i++)
        {
            var line = lines[i];
            var eq = line.IndexOf('=');
            if (eq <= 0 || line.TrimStart().StartsWith('#'))
            {
                continue;
            }
            var key = line[..eq].Trim();
            if (pending.TryGetValue(key, out var value))
            {
                lines[i] = $"{key} = {value}";
                pending.Remove(key);
            }
        }
        foreach (var (key, value) in pending)
        {
            lines.Add($"{key} = {value}");
        }

        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllLines(path, lines, new UTF8Encoding(false));
    }

    private static int RunHidden(string file, string? arguments, bool wait, string[]? args = null)
    {
        var psi = new ProcessStartInfo(file)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WorkingDirectory = Path.GetDirectoryName(file) is { Length: > 0 } d && Directory.Exists(d)
                ? d : Environment.CurrentDirectory,
        };
        if (args != null)
        {
            foreach (var a in args)
            {
                psi.ArgumentList.Add(a);
            }
        }
        else if (arguments != null)
        {
            psi.Arguments = arguments;
        }
        try
        {
            using var p = Process.Start(psi);
            if (p == null)
            {
                return -1;
            }
            if (!wait)
            {
                return 0;
            }
            p.WaitForExit(60_000);
            return p.HasExited ? p.ExitCode : -1;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            return -1;
        }
    }

    private static void WaitForServiceState(string state, TimeSpan timeout)
    {
        var deadline = DateTime.UtcNow + timeout;
        while (DateTime.UtcNow < deadline)
        {
            var psi = new ProcessStartInfo("sc.exe", $"query {ServiceName}")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
            };
            using var p = Process.Start(psi);
            var output = p?.StandardOutput.ReadToEnd() ?? "";
            p?.WaitForExit();
            if (output.Contains(state, StringComparison.OrdinalIgnoreCase))
            {
                return;
            }
            Thread.Sleep(500);
        }
    }

    /// <summary>Runs elevated: restarts Sunshine, which then lists the screens again.</summary>
    public static void RestartService()
    {
        RunHidden("sc.exe", $"stop {ServiceName}", wait: true);
        WaitForServiceState("STOPPED", TimeSpan.FromSeconds(15));
        RunHidden("sc.exe", $"start {ServiceName}", wait: true);
    }

    public static void StartService()
    {
        var psi = new ProcessStartInfo("sc.exe", $"start {ServiceName}")
        {
            UseShellExecute = true,
            Verb = "runas",
            WindowStyle = ProcessWindowStyle.Hidden,
        };
        try
        {
            Process.Start(psi)?.WaitForExit(15_000);
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // Declined
        }
    }

    // ---- Pairing ----

    private sealed class PendingPairings
    {
        [JsonPropertyName("pairings")] public List<PendingPairing> Pairings { get; set; } = new();
    }

    public sealed class PendingPairing
    {
        [JsonPropertyName("id")] public string Id { get; set; } = "";
        [JsonPropertyName("name")] public string Name { get; set; } = "";
        [JsonPropertyName("address")] public string Address { get; set; } = "";
    }

    private sealed class StatusResponse
    {
        [JsonPropertyName("status")] public bool Status { get; set; }
    }

    /// <summary>
    /// Waits until Sunshine reports a pairing request from the TV at
    /// <paramref name="tvAddress"/> and returns it.
    /// Sunshine before v2026.906 cannot list pending requests; then a request with an empty
    /// <see cref="PendingPairing.Id"/> is returned and the PIN is sent the old way.
    /// </summary>
    public async Task<PendingPairing?> WaitForPairingRequestAsync(string tvAddress, TimeSpan timeout, CancellationToken ct)
    {
        using var http = CreateApiClient();
        var deadline = DateTime.UtcNow + timeout;
        while (DateTime.UtcNow < deadline)
        {
            ct.ThrowIfCancellationRequested();
            using var resp = await http.GetAsync(ApiBase + "/api/pin", ct);
            if (IsLegacyPinApi(resp.StatusCode))
            {
                // Give the TV's pairing request a moment to reach Sunshine
                await Task.Delay(1500, ct);
                return new PendingPairing { Id = "", Address = tvAddress };
            }
            resp.EnsureSuccessStatusCode();
            var pending = await resp.Content.ReadFromJsonAsync<PendingPairings>(cancellationToken: ct);
            if (pending != null)
            {
                var match = pending.Pairings.FirstOrDefault(p => SameAddress(p.Address, tvAddress));
                if (match != null)
                {
                    return match;
                }
                // Only one device is pairing: it must be our TV even if the address is written differently
                if (pending.Pairings.Count == 1)
                {
                    return pending.Pairings[0];
                }
            }
            await Task.Delay(700, ct);
        }
        return null;
    }

    /// <summary>Approves the pairing with the PIN shown on the TV. Blocks until Sunshine finishes the handshake.</summary>
    public async Task<bool> SubmitPinAsync(PendingPairing pairing, string pin, string tvName, CancellationToken ct)
    {
        using var http = CreateApiClient(TimeSpan.FromSeconds(60));
        var name = string.IsNullOrWhiteSpace(tvName) ? "Proyecta TV" : tvName;
        if (name.Length > 100)
        {
            name = name[..100];
        }
        using var resp = await http.PostAsJsonAsync(ApiBase + "/api/pin", BuildPinRequest(pairing, pin, name), ct);
        if (!resp.IsSuccessStatusCode)
        {
            return false;
        }
        var result = await resp.Content.ReadFromJsonAsync<StatusResponse>(cancellationToken: ct);
        return result?.Status == true;
    }

    /// <summary>Sunshine before v2026.906 has no GET /api/pin.</summary>
    internal static bool IsLegacyPinApi(HttpStatusCode status) =>
        status is HttpStatusCode.NotFound or HttpStatusCode.MethodNotAllowed;

    /// <summary>The body of POST /api/pin for the current API, or the old one when there is no pairing id.</summary>
    internal static object BuildPinRequest(PendingPairing pairing, string pin, string name) =>
        string.IsNullOrEmpty(pairing.Id)
            ? new { pin, name }
            : new { pairing_id = pairing.Id, pin, name };

    /// <summary>Installed Sunshine version (for example "2026.914.233613"), or null.</summary>
    public static string? InstalledVersion()
    {
        var exe = FindExecutable();
        if (exe == null)
        {
            return null;
        }
        var info = FileVersionInfo.GetVersionInfo(exe);
        var v = info.ProductVersion ?? info.FileVersion;
        return string.IsNullOrWhiteSpace(v) ? null : v.Trim();
    }

    /// <summary>True when the installed version is the one Proyecta was tested with.</summary>
    public static bool IsTestedVersion(string? installed) =>
        installed != null && NormalizeVersion(installed) == NormalizeVersion(TestedVersion);

    internal static string NormalizeVersion(string v)
    {
        v = v.Trim().TrimStart('v', 'V');
        var plus = v.IndexOfAny(new[] { '+', '-', ' ' });
        return plus > 0 ? v[..plus] : v;
    }

    private static bool SameAddress(string a, string b)
    {
        static string Norm(string s) => s.StartsWith("::ffff:", StringComparison.OrdinalIgnoreCase) ? s[7..] : s;
        return string.Equals(Norm(a), Norm(b), StringComparison.OrdinalIgnoreCase);
    }

    // ---- Paired TVs (Sunshine's client list) ----

    public sealed class PairedClient
    {
        [JsonPropertyName("name")] public string Name { get; set; } = "";
        [JsonPropertyName("uuid")] public string Uuid { get; set; } = "";
    }

    private sealed class ClientList
    {
        [JsonPropertyName("named_certs")] public List<PairedClient> NamedCerts { get; set; } = new();
    }

    /// <summary>
    /// The name a TV is paired under in Sunshine: its name plus the start of its id, so that two TVs
    /// with the same name can be told apart (and one can be forgotten without the other).
    /// </summary>
    public static string PairingName(string tvName, string? tvId)
    {
        var name = string.IsNullOrWhiteSpace(tvName) ? "Proyecta TV" : tvName.Trim();
        if (!string.IsNullOrEmpty(tvId))
        {
            name += " (" + (tvId.Length > 6 ? tvId[..6] : tvId) + ")";
        }
        return name.Length > 100 ? name[..100] : name;
    }

    internal static List<PairedClient> ParseClients(string json)
    {
        try
        {
            return JsonSerializer.Deserialize<ClientList>(json)?.NamedCerts ?? new List<PairedClient>();
        }
        catch (JsonException)
        {
            return new List<PairedClient>();
        }
    }

    /// <summary>
    /// The Sunshine entries of a TV: those with its pairing name, or, for TVs paired before Proyecta
    /// added the id to the name, the one entry with its plain name (only if there is exactly one).
    /// </summary>
    internal static List<string> ClientsOf(List<PairedClient> clients, string? pairingName, string? plainName)
    {
        var exact = clients.Where(c => !string.IsNullOrEmpty(pairingName) && c.Name == pairingName)
            .Select(c => c.Uuid).ToList();
        if (exact.Count > 0)
        {
            return exact;
        }
        var plain = clients.Where(c => !string.IsNullOrEmpty(plainName) && c.Name == plainName).ToList();
        return plain.Count == 1 ? new List<string> { plain[0].Uuid } : new List<string>();
    }

    /// <summary>
    /// When a TV pairs again (for example after it forgot this computer), Sunshine keeps the old entry
    /// too. Returns the older entries with this pairing name; the last one is the new pairing.
    /// </summary>
    internal static List<string> OlderDuplicates(List<PairedClient> clients, string pairingName)
    {
        var same = clients.Where(c => c.Name == pairingName).Select(c => c.Uuid).ToList();
        return same.Count > 1 ? same.Take(same.Count - 1).ToList() : new List<string>();
    }

    public async Task<List<PairedClient>> ListClientsAsync(CancellationToken ct = default)
    {
        using var http = CreateApiClient();
        return ParseClients(await http.GetStringAsync(ApiBase + "/api/clients/list", ct));
    }

    private async Task<bool> UnpairAsync(HttpClient http, string uuid, CancellationToken ct)
    {
        using var resp = await http.PostAsJsonAsync(ApiBase + "/api/clients/unpair", new { uuid }, ct);
        if (!resp.IsSuccessStatusCode)
        {
            return false;
        }
        var result = await resp.Content.ReadFromJsonAsync<StatusResponse>(cancellationToken: ct);
        return result?.Status == true;
    }

    /// <summary>Unpairs a TV, so it asks for the PIN again next time. Returns how many entries were removed.</summary>
    public async Task<int> UnpairTvAsync(string? pairingName, string? plainName, CancellationToken ct = default)
    {
        using var http = CreateApiClient();
        var clients = ParseClients(await http.GetStringAsync(ApiBase + "/api/clients/list", ct));
        var removed = 0;
        foreach (var uuid in ClientsOf(clients, pairingName, plainName))
        {
            if (await UnpairAsync(http, uuid, ct))
            {
                removed++;
            }
        }
        return removed;
    }

    /// <summary>After a pairing, removes the older Sunshine entries of the same TV. Best effort.</summary>
    public async Task RemoveOlderPairingsAsync(string pairingName, CancellationToken ct = default)
    {
        try
        {
            using var http = CreateApiClient();
            var clients = ParseClients(await http.GetStringAsync(ApiBase + "/api/clients/list", ct));
            foreach (var uuid in OlderDuplicates(clients, pairingName))
            {
                await UnpairAsync(http, uuid, ct);
            }
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            // Only tidiness: the new pairing works either way
        }
    }

    private HttpClient CreateApiClient(TimeSpan? timeout = null)
    {
        var handler = new HttpClientHandler
        {
            UseProxy = false,
            // Sunshine uses a self-signed certificate. We only ever connect to
            // this computer (localhost), so accepting it here is safe.
            ServerCertificateCustomValidationCallback = (req, _, _, _) =>
                req.RequestUri is { IsLoopback: true },
        };
        var http = new HttpClient(handler) { Timeout = timeout ?? TimeSpan.FromSeconds(10) };
        var creds = Credentials();
        var token = Convert.ToBase64String(Encoding.UTF8.GetBytes($"{creds?.User}:{creds?.Password}"));
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Basic", token);
        return http;
    }
}
