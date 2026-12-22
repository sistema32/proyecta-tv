using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;
using System.Text;

namespace ProyectaPC.Services;

/// <summary>
/// Two TVs with different content: a second Sunshine, run as this user while it is needed, on its
/// own port (<see cref="Port"/>), with its own account, keys and paired TVs in
/// %LOCALAPPDATA%\Proyecta\tv2. One TV shows the real screen (the main Sunshine) and the other the
/// extended desktop (the virtual monitor, through this one). The TV is told the port when it is
/// asked to cast, so it connects to this one.
///
/// Neither Sunshine switches screens on or off here: Proyecta PC does (VirtualDisplay.SwitchOn
/// and SwitchOff). Both Sunshines keep that state in the same file next to sunshine.exe, which a
/// user cannot write and the second one would otherwise undo for the main one. So this is not
/// offered while the main Sunshine is set to extend (it would be switching the virtual monitor).
/// </summary>
public sealed class SecondScreen
{
    /// <summary>Base port of the second Sunshine (the main one uses 47989); none of its ports overlap.</summary>
    public const int Port = 47889;

    private readonly AppSettings _settings;
    private Process? _process;

    public SecondScreen(AppSettings settings)
    {
        _settings = settings;
        Manager = new SunshineManager(settings, Port, Credentials);
    }

    /// <summary>Pairing and PINs for the TVs that show the other screen.</summary>
    public SunshineManager Manager { get; }

    public static string Dir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Proyecta", "tv2");

    public bool IsRunning => _process is { HasExited: false };

    private (string User, string Password)? Credentials()
    {
        var password = _settings.GetSecondPassword();
        return password == null ? null : ("proyecta", password);
    }

    /// <summary>
    /// What the second Sunshine shows (the virtual monitor), or why it cannot.
    /// </summary>
    public static (string? OutputName, bool Extend, string? Problem) ChooseContent(bool mainExtends, string? virtualId)
    {
        if (mainExtends)
        {
            return (null, false, "Para mostrar contenido distinto en dos TVs, la primera TV debe mostrar una pantalla " +
                                 "real: en Menú → Elegir la pantalla que se muestra, elige «Automática» o un monitor, no " +
                                 "«La TV como segunda pantalla». La segunda TV mostrará entonces la pantalla extendida.");
        }
        if (virtualId == null)
        {
            return (null, false, "Para mostrar otra pantalla en una segunda TV hace falta la segunda pantalla. " +
                                 "Instálala en Menú → Elegir la pantalla que se muestra.");
        }
        return (virtualId, false, null);
    }

    /// <summary>The second Sunshine's settings: its own files, port and screen; no input, no tray.</summary>
    internal static string Config(string dir, string outputName, bool extend, string pcName) => string.Join("\n", new[]
    {
        $"port = {Port}",
        $"sunshine_name = {pcName} (2)",
        $"file_state = {Path.Combine(dir, "sunshine_state.json")}",
        $"credentials_file = {Path.Combine(dir, "sunshine_state.json")}",
        $"pkey = {Path.Combine(dir, "credentials", "cakey.pem")}",
        $"cert = {Path.Combine(dir, "credentials", "cacert.pem")}",
        $"file_apps = {Path.Combine(dir, "apps.json")}",
        $"log_path = {Path.Combine(dir, "sunshine.log")}",
        "origin_web_ui_allowed = pc",
        "keyboard = disabled",
        "mouse = disabled",
        "controller = disabled",
        "system_tray = disabled",
        "upnp = disabled",
        $"output_name = {outputName}",
        $"dd_configuration_option = {(extend ? "ensure_active" : "disabled")}",
        "dd_resolution_option = auto",
        "",
    });

    /// <summary>
    /// Starts the second Sunshine (if it is not running) showing the other screen. Returns null
    /// when it answers on its port, or what went wrong.
    /// </summary>
    public async Task<string?> StartAsync(bool mainExtends, string? virtualId)
    {
        var (output, extend, problem) = ChooseContent(mainExtends, virtualId);
        if (problem != null)
        {
            return problem;
        }
        var exe = SunshineManager.FindExecutable();
        if (exe == null)
        {
            return "Sunshine no está instalado.";
        }
        Directory.CreateDirectory(Path.Combine(Dir, "credentials"));
        var conf = Path.Combine(Dir, "sunshine.conf");
        var apps = Path.Combine(Dir, "apps.json");
        if (!File.Exists(apps))
        {
            await File.WriteAllTextAsync(apps, "{\"env\":{},\"apps\":[{\"name\":\"Desktop\",\"image-path\":\"desktop.png\"}]}");
        }
        // The extended desktop: on before the TV connects, so Sunshine finds the screen
        if (!VirtualDisplay.SwitchOn())
        {
            return "Windows no encendió la pantalla virtual.";
        }
        var settings = Config(Dir, output!, extend, Environment.MachineName);
        var changed = !File.Exists(conf) || await File.ReadAllTextAsync(conf) != settings;
        if (changed && IsRunning)
        {
            Stop();
        }
        await File.WriteAllTextAsync(conf, settings, new UTF8Encoding(false));

        if (Credentials() == null)
        {
            var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
            var creds = Run(exe, conf, "--creds", "proyecta", password);
            if (creds == null || !creds.WaitForExit(30000) || creds.ExitCode != 0)
            {
                return "No se pudo preparar la segunda pantalla de Sunshine.";
            }
            _settings.SetSecondPassword(password);
            _settings.Save();
        }

        if (!IsRunning)
        {
            _process = Run(exe, conf);
            if (_process == null)
            {
                return "No se pudo abrir la segunda pantalla de Sunshine.";
            }
        }
        for (var i = 0; i < 40; i++)
        {
            if (await SunshineManager.IsLocalPortOpenAsync(Port))
            {
                return null;
            }
            if (!IsRunning)
            {
                return "La segunda pantalla de Sunshine se cerró al abrirse. Revisa " + Path.Combine(Dir, "sunshine.log");
            }
            await Task.Delay(500);
        }
        return "La segunda pantalla de Sunshine no respondió.";
    }

    /// <summary>Ends the second Sunshine, and switches the virtual monitor off if it used it.</summary>
    public void Stop()
    {
        var p = _process;
        _process = null;
        if (p == null)
        {
            return;
        }
        try
        {
            if (!p.HasExited)
            {
                p.Kill(entireProcessTree: true);
                p.WaitForExit(5000);
            }
        }
        catch (Exception ex) when (ex is InvalidOperationException or System.ComponentModel.Win32Exception)
        {
        }
        finally
        {
            p.Dispose();
        }
        // Ended without Sunshine's own clean-up: the virtual monitor must not stay on
        VirtualDisplay.SwitchOff();
    }

    private static Process? Run(string exe, params string[] args)
    {
        var psi = new ProcessStartInfo(exe)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WorkingDirectory = Path.GetDirectoryName(exe)!,
        };
        foreach (var a in args)
        {
            psi.ArgumentList.Add(a);
        }
        try
        {
            return Process.Start(psi);
        }
        catch (System.ComponentModel.Win32Exception)
        {
            return null;
        }
    }
}
