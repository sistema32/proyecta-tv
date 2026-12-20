using System.Diagnostics;
using System.Net.Http;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// Checks everything casting depends on and shows a report that can be copied and sent to
/// whoever is helping: Sunshine, the firewall, the network profile, and each known TV.
/// </summary>
public sealed class DiagnosticsWindow : DarkDialog
{
    private readonly SunshineManager _sunshine;
    private readonly AppSettings _settings;
    private readonly TextBox _report;
    private readonly List<string> _extraTvs = new();

    public DiagnosticsWindow(Window owner, SunshineManager sunshine, AppSettings settings) : base(owner, "Diagnóstico", 720)
    {
        _sunshine = sunshine;
        _settings = settings;
        Body.Children.Add(Paragraph("Revisa lo necesario para transmitir. Si algo falla, presiona «Copiar informe» y envíalo a quien te ayude."));
        _report = new TextBox
        {
            IsReadOnly = true,
            FontFamily = new FontFamily("Consolas"),
            FontSize = 12.5,
            Height = 380,
            Margin = new Thickness(0, 14, 0, 0),
            Padding = new Thickness(10),
            Background = FieldBg,
            Foreground = Brushes.White,
            BorderThickness = new Thickness(0),
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            TextWrapping = TextWrapping.NoWrap,
        };
        Body.Children.Add(_report);

        AddButton("Probar una TV…", async (_, _) => await TestTvAsync());
        AddButton("Copiar informe", (_, _) => Clipboard.SetText(_report.Text));
        AddButton("Volver a revisar", async (_, _) => await RunAsync());
        AddButton("Cerrar", (_, _) => Close(), primary: true);
        Loaded += async (_, _) => await RunAsync();
    }

    private async Task TestTvAsync()
    {
        var text = InputDialog.Ask(this, "Probar una TV",
            "Escribe la IP o el código de sala que muestra la TV.",
            v => TvConfig.ResolveTarget(v, out var e) == null ? e : null, 40);
        var ip = text == null ? null : TvConfig.ResolveTarget(text, out _);
        if (ip != null && !_extraTvs.Contains(ip))
        {
            _extraTvs.Add(ip);
            await RunAsync();
        }
    }

    private async Task RunAsync()
    {
        _report.Text = "Revisando…";
        var sb = new StringBuilder();
        void Line(string label, string value) => sb.AppendLine($"{label,-28}{value}");

        var version = typeof(DiagnosticsWindow).Assembly.GetName().Version?.ToString(3) ?? "?";
        sb.AppendLine($"Proyecta PC {version} — {DateTime.Now:yyyy-MM-dd HH:mm:ss}");
        Line("Windows", Environment.OSVersion.VersionString);
        Line("Equipo", Environment.MachineName);
        sb.AppendLine();

        // Network
        var net = await Task.Run(NetInfo.Current);
        sb.AppendLine("RED");
        Line("  Conexión", net.Label);
        Line("  IP", net.Ip);
        Line("  Perfil de Windows", net.Category switch
        {
            NetworkCategory.Public => "PÚBLICA — Windows bloquea la búsqueda de TVs (cámbiala a privada)",
            NetworkCategory.Private => "privada",
            NetworkCategory.Domain => "dominio",
            _ => "desconocido",
        });
        sb.AppendLine();

        // Sunshine
        sb.AppendLine("SUNSHINE");
        var exe = SunshineManager.FindExecutable();
        Line("  Instalado", exe ?? "NO");
        if (exe != null)
        {
            var installed = SunshineManager.InstalledVersion();
            Line("  Versión", (installed ?? "?") + (SunshineManager.IsTestedVersion(installed)
                ? " (probada con Proyecta)"
                : $" — Proyecta se probó con {SunshineManager.TestedVersion}"));
            Line("  Servicio", await Task.Run(SunshineManager.ServiceState) ?? "no existe");
            Line("  Puerto 47989 (TVs)", await SunshineManager.IsStreamingPortOpenAsync() ? "escuchando" : "CERRADO");
            Line("  Puerto 47990 (API local)", await SunshineManager.IsLocalPortOpenAsync(47990) ? "escuchando" : "CERRADO");
            Line("  Estado para Proyecta", (await _sunshine.GetStatusAsync()) switch
            {
                SunshineStatus.Ready => "listo",
                SunshineStatus.NeedsSetup => "FALTA CONFIGURAR (menú → Configurar Sunshine de nuevo)",
                SunshineStatus.NotRunning => "DETENIDO",
                _ => "no instalado",
            });
            Line("  Regla de firewall", await Task.Run(SunshineManager.FirewallRulePresent)
                ? "presente" : "FALTA (menú → Configurar Sunshine de nuevo)");
            var display = SunshineManager.ConfiguredDisplay();
            Line("  Pantalla elegida", string.IsNullOrEmpty(display) ? "automática" : display);
        }
        sb.AppendLine();

        // TVs
        sb.AppendLine("TVS");
        var found = await TvDiscovery.ScanAsync(TimeSpan.FromSeconds(3));
        Line("  Encontradas por mDNS", found.Count == 0
            ? "ninguna (red pública, firewall, o la red bloquea mDNS)"
            : string.Join(", ", found.Select(t => $"{t.Name} ({t.Address})")));
        var targets = found.Select(t => (t.Name, t.Address))
            .Concat(_settings.KnownTvs.Select(k => (Name: (k.Paired ? "TV emparejada: " : "TV agregada a mano: ") + k.Name, k.Address)))
            .Concat(_extraTvs.Select(ip => (Name: "TV probada", Address: ip)))
            .DistinctBy(t => t.Address)
            .ToList();
        foreach (var (name, address) in targets)
        {
            var watch = Stopwatch.StartNew();
            try
            {
                var info = await new ReceiverClient(address).GetInfoAsync();
                Line($"  {address}", $"responde en {watch.ElapsedMilliseconds} ms: «{info?.Name}», estado {info?.State}" +
                                     (info?.RoomCode != null ? $", código {info.RoomCode}" : ""));
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
                Line($"  {address}", "NO RESPONDE — " + ReceiverClient.ExplainFailure(ex, name, address));
            }
        }
        if (targets.Count == 0)
        {
            sb.AppendLine("  (Usa «Probar una TV…» con la IP o el código de sala que muestra la TV.)");
        }
        _report.Text = sb.ToString();
    }
}
