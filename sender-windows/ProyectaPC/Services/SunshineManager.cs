using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Serialization;

namespace ProyectaPC.Services;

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
    public const string ServiceName = "SunshineService";
    public const string ReleasesUrl = "https://github.com/LizardByte/Sunshine/releases/latest";
    private const string ApiBase = "https://localhost:47990";
    private const int StreamHttpPort = 47989;

    private readonly AppSettings _settings;

    public SunshineManager(AppSettings settings)
    {
        _settings = settings;
    }

    // ---- Locating the installation ----

    public static string? FindExecutable()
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
        if (!await IsPortOpenAsync(StreamHttpPort))
        {
            return string.IsNullOrEmpty(_settings.SunshineUser) ? SunshineStatus.NeedsSetup : SunshineStatus.NotRunning;
        }
        if (string.IsNullOrEmpty(_settings.SunshineUser) || _settings.GetSunshinePassword() == null)
        {
            return SunshineStatus.NeedsSetup;
        }
        return await CredentialsWorkAsync() ? SunshineStatus.Ready : SunshineStatus.NeedsSetup;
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

        progress.Report("Buscando la última versión de Sunshine…");
        var release = await http.GetFromJsonAsync<GithubRelease>(
            "https://api.github.com/repos/LizardByte/Sunshine/releases/latest", ct)
            ?? throw new InvalidOperationException("No se pudo leer la versión más reciente de Sunshine.");

        var asset = release.Assets.FirstOrDefault(a =>
                        a.Name.Contains("windows", StringComparison.OrdinalIgnoreCase)
                        && a.Name.EndsWith("installer.exe", StringComparison.OrdinalIgnoreCase))
                    ?? throw new InvalidOperationException(
                        "No se encontró el instalador de Windows en la versión " + release.TagName + ".");

        var target = Path.Combine(Path.GetTempPath(), asset.Name);
        progress.Report($"Descargando Sunshine {release.TagName}…");
        await using (var src = await http.GetStreamAsync(asset.DownloadUrl, ct))
        await using (var dst = File.Create(target))
        {
            await src.CopyToAsync(dst, ct);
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
    public async Task<bool> RunSetupElevatedAsync()
    {
        var user = "proyecta";
        var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();

        var self = Environment.ProcessPath ?? throw new InvalidOperationException("Ruta de la app desconocida");
        var psi = new ProcessStartInfo(self)
        {
            UseShellExecute = true,
            Verb = "runas",
            WindowStyle = ProcessWindowStyle.Hidden,
        };
        psi.ArgumentList.Add("--setup");
        psi.ArgumentList.Add(user);
        psi.ArgumentList.Add(password);
        psi.ArgumentList.Add(_settings.AllowRemoteInput ? "input-on" : "input-off");

        Process? proc;
        try
        {
            proc = Process.Start(psi);
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // The user declined the administrator prompt
            return false;
        }
        if (proc == null)
        {
            return false;
        }
        await proc.WaitForExitAsync();
        if (proc.ExitCode != 0)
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
    public static int ApplySetup(string user, string password, bool allowInput)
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
        });

        RunHidden("sc.exe", $"start {ServiceName}", wait: true);
        return 0;
    }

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
    /// </summary>
    public async Task<PendingPairing?> WaitForPairingRequestAsync(string tvAddress, TimeSpan timeout, CancellationToken ct)
    {
        using var http = CreateApiClient();
        var deadline = DateTime.UtcNow + timeout;
        while (DateTime.UtcNow < deadline)
        {
            ct.ThrowIfCancellationRequested();
            var pending = await http.GetFromJsonAsync<PendingPairings>(ApiBase + "/api/pin", ct);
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
        using var resp = await http.PostAsJsonAsync(ApiBase + "/api/pin",
            new { pairing_id = pairing.Id, pin, name = name.Length > 100 ? name[..100] : name }, ct);
        if (!resp.IsSuccessStatusCode)
        {
            return false;
        }
        var result = await resp.Content.ReadFromJsonAsync<StatusResponse>(cancellationToken: ct);
        return result?.Status == true;
    }

    private static bool SameAddress(string a, string b)
    {
        static string Norm(string s) => s.StartsWith("::ffff:", StringComparison.OrdinalIgnoreCase) ? s[7..] : s;
        return string.Equals(Norm(a), Norm(b), StringComparison.OrdinalIgnoreCase);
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
        var token = Convert.ToBase64String(Encoding.UTF8.GetBytes(
            $"{_settings.SunshineUser}:{_settings.GetSunshinePassword()}"));
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Basic", token);
        return http;
    }
}
