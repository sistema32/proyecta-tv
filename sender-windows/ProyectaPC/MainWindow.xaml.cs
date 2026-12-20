using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;
using ProyectaPC.Services;

namespace ProyectaPC;

public partial class MainWindow : Window
{
    private readonly AppSettings _settings = AppSettings.Load();
    private readonly SunshineManager _sunshine;
    private readonly DispatcherTimer _scanTimer = new() { Interval = TimeSpan.FromSeconds(20) };

    private List<TvEntry> _tvs = new();
    private TvEntry? _selected;
    private TvEntry? _casting;
    private bool _busy;
    private bool _scanning;
    private SunshineStatus _sunshineStatus = SunshineStatus.NotInstalled;
    private CancellationTokenSource? _castCts;

    public MainWindow()
    {
        InitializeComponent();
        _sunshine = new SunshineManager(_settings);
        TxtVersion.Text = "v" + (typeof(MainWindow).Assembly.GetName().Version?.ToString(3) ?? "0.1.0");
        MenuAllowInput.IsChecked = _settings.AllowRemoteInput;

        Loaded += async (_, _) =>
        {
            UpdateFooter();
            RenderTvs();
            await RefreshSunshineAsync();
            await ScanAsync();
            _scanTimer.Tick += async (_, _) =>
            {
                UpdateFooter();
                await ScanAsync();
                await RefreshCastingStateAsync();
            };
            _scanTimer.Start();

            // Connecting or disconnecting the network updates the window right away
            NetworkChange.NetworkAddressChanged += (_, _) => Dispatcher.InvokeAsync(async () =>
            {
                await Task.Delay(1500);
                UpdateFooter();
                UpdateCastButton();
                await ScanAsync();
            });
        };
        Closing += async (_, _) =>
        {
            // Leave the TV free when the app is closed
            if (_casting != null)
            {
                try
                {
                    await new ReceiverClient(_casting.Address, _casting.Port).StopAsync();
                }
                catch (Exception)
                {
                    // Nothing else to do on exit
                }
            }
        };
    }

    // ---- Title bar ----

    private void Close_Click(object sender, RoutedEventArgs e) => Close();
    private void Minimize_Click(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

    private void Menu_Click(object sender, RoutedEventArgs e)
    {
        BtnMenu.ContextMenu!.PlacementTarget = BtnMenu;
        BtnMenu.ContextMenu.Placement = PlacementMode.Bottom;
        BtnMenu.ContextMenu.IsOpen = true;
    }

    private void Help_Click(object sender, RoutedEventArgs e)
    {
        MessageBox.Show(this,
            "1. En la TV, abre la app Proyecta TV. Muestra su nombre y su dirección.\n\n" +
            "2. Conecta este computador a la misma red que la TV.\n\n" +
            "3. Elige la TV en la lista y presiona Transmitir.\n\n" +
            "4. La primera vez, la TV muestra un PIN de 4 dígitos: escríbelo aquí.\n\n" +
            "Si la TV no aparece, usa \"Agregar TV por IP\" con la dirección que muestra la TV.",
            "Cómo usar Proyecta", MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private void MenuAbout_Click(object sender, RoutedEventArgs e)
    {
        MessageBox.Show(this,
            "Proyecta " + TxtVersion.Text + "\n\n" +
            "Muestra la pantalla de este computador en una TV con Proyecta TV.\n" +
            "Usa Sunshine (LizardByte) para capturar y transmitir la pantalla.\n\n" +
            "Software libre, licencia GPL-3.0.",
            "Acerca de Proyecta", MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private async void MenuAllowInput_Click(object sender, RoutedEventArgs e)
    {
        _settings.AllowRemoteInput = MenuAllowInput.IsChecked;
        _settings.Save();
        // Re-apply Sunshine's configuration with the new input setting
        await SetupSunshineAsync();
    }

    private async void MenuSetup_Click(object sender, RoutedEventArgs e) => await SetupSunshineAsync();

    // ---- Sunshine ----

    private async Task RefreshSunshineAsync()
    {
        _sunshineStatus = await _sunshine.GetStatusAsync();
        switch (_sunshineStatus)
        {
            case SunshineStatus.Ready:
                SetSunshineChip("#3DDC84", "Sunshine listo", null);
                break;
            case SunshineStatus.NotInstalled:
                SetSunshineChip("#FF8A80", "Falta instalar Sunshine", "Instalar Sunshine");
                break;
            case SunshineStatus.NeedsSetup:
                SetSunshineChip("#FFC145", "Sunshine necesita configurarse", "Configurar");
                break;
            case SunshineStatus.NotRunning:
                SetSunshineChip("#FFC145", "Sunshine está detenido", "Iniciar Sunshine");
                break;
        }
        UpdateCastButton();
    }

    private void SetSunshineChip(string color, string text, string? action)
    {
        DotSunshine.Fill = (Brush)new BrushConverter().ConvertFromString(color)!;
        TxtSunshine.Text = text;
        BtnSunshineAction.Content = action;
        BtnSunshineAction.Visibility = action == null ? Visibility.Collapsed : Visibility.Visible;
    }

    private async void SunshineAction_Click(object sender, RoutedEventArgs e)
    {
        BtnSunshineAction.IsEnabled = false;
        try
        {
            switch (_sunshineStatus)
            {
                case SunshineStatus.NotInstalled:
                    var progress = new Progress<string>(msg => TxtSunshine.Text = msg);
                    await SunshineManager.InstallAsync(progress, CancellationToken.None);
                    await SetupSunshineAsync();
                    break;
                case SunshineStatus.NeedsSetup:
                    await SetupSunshineAsync();
                    break;
                case SunshineStatus.NotRunning:
                    TxtSunshine.Text = "Iniciando Sunshine…";
                    SunshineManager.StartService();
                    await Task.Delay(2000);
                    break;
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, ex.Message, "Sunshine", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            BtnSunshineAction.IsEnabled = true;
            await RefreshSunshineAsync();
        }
    }

    private async Task SetupSunshineAsync()
    {
        if (SunshineManager.FindExecutable() == null)
        {
            await RefreshSunshineAsync();
            return;
        }
        TxtSunshine.Text = "Configurando Sunshine (acepta el permiso de administrador)…";
        var ok = await _sunshine.RunSetupElevatedAsync();
        if (!ok)
        {
            MessageBox.Show(this,
                "No se pudo configurar Sunshine. Hace falta aceptar el permiso de administrador una vez.",
                "Sunshine", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        await RefreshSunshineAsync();
    }

    // ---- Discovery ----

    private void Refresh_Click(object sender, RoutedEventArgs e) => _ = ScanAsync();

    private async Task ScanAsync()
    {
        if (_scanning)
        {
            return;
        }
        _scanning = true;
        try
        {
            if (!NetInfo.IsConnected())
            {
                _tvs = new List<TvEntry>();
                TxtScan.Text = "Sin conexión de red: conecta este computador a la misma red que la TV";
                RenderTvs();
                return;
            }
            TxtScan.Text = "Buscando…";
            var found = await TvDiscovery.ScanAsync(TimeSpan.FromSeconds(3));

            // TVs added by hand are always listed; ask them for their name
            foreach (var ip in _settings.ManualTvs)
            {
                if (found.Any(t => t.Address == ip))
                {
                    continue;
                }
                string name = ip;
                try
                {
                    var info = await new ReceiverClient(ip).GetInfoAsync();
                    if (!string.IsNullOrEmpty(info?.Name))
                    {
                        name = info.Name;
                    }
                }
                catch (Exception)
                {
                    // Offline: still listed so the user sees it
                }
                found.Add(new TvEntry(name, ip, ReceiverClient.DefaultPort, null, true));
            }

            _tvs = found.OrderBy(t => t.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
            if (_selected != null)
            {
                _selected = _tvs.FirstOrDefault(t => t.Address == _selected.Address) ?? _selected;
            }
            TxtScan.Text = _tvs.Count == 0 ? "No se encontraron TVs" : $"{_tvs.Count} encontrada(s)";
            RenderTvs();
        }
        finally
        {
            _scanning = false;
        }
    }

    private void RenderTvs()
    {
        TvPanel.Children.Clear();
        foreach (var tv in _tvs)
        {
            var card = new ToggleButton
            {
                Style = (Style)FindResource("TvCard"),
                IsChecked = _selected?.Address == tv.Address,
                Tag = tv,
                Content = BuildCardContent(tv),
            };
            card.Click += (_, _) =>
            {
                _selected = tv;
                RenderTvs();
                UpdateCastButton();
            };
            TvPanel.Children.Add(card);
        }

        // "Add by IP" card
        var add = new Button
        {
            Width = 190,
            Height = 150,
            Margin = new Thickness(0, 0, 16, 16),
            Cursor = System.Windows.Input.Cursors.Hand,
            Template = BuildDashedCardTemplate(),
            Content = BuildCardContent(null),
        };
        add.Click += AddTv_Click;
        TvPanel.Children.Add(add);
    }

    private UIElement BuildCardContent(TvEntry? tv)
    {
        var panel = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
        var circle = new Border
        {
            Width = 56,
            Height = 56,
            CornerRadius = new CornerRadius(28),
            HorizontalAlignment = HorizontalAlignment.Center,
            Background = tv == null
                ? new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40))
                : new LinearGradientBrush(Color.FromRgb(0x2E, 0x7D, 0xF6), Color.FromRgb(0x1B, 0xC5, 0xE0), 45),
            Child = new Path
            {
                Data = (Geometry)FindResource(tv == null ? "AddIcon" : "TvIcon"),
                Fill = Brushes.White,
                Stretch = Stretch.Uniform,
                Margin = new Thickness(15),
            },
        };
        panel.Children.Add(circle);
        panel.Children.Add(new TextBlock
        {
            Text = tv?.Name ?? "Agregar TV por IP",
            FontSize = 15,
            FontWeight = FontWeights.SemiBold,
            Foreground = Brushes.White,
            Margin = new Thickness(0, 12, 0, 0),
            TextAlignment = TextAlignment.Center,
            TextTrimming = TextTrimming.CharacterEllipsis,
            MaxWidth = 160,
        });
        var detail = tv == null ? "Si no aparece en la lista"
            : _casting?.Address == tv.Address ? "Transmitiendo" : tv.Address;
        panel.Children.Add(new TextBlock
        {
            Text = detail,
            FontSize = 12,
            Foreground = _casting?.Address == tv?.Address && tv != null
                ? new SolidColorBrush(Color.FromRgb(0x3D, 0xDC, 0x84))
                : (Brush)FindResource("TextSoft"),
            Margin = new Thickness(0, 4, 0, 0),
            TextAlignment = TextAlignment.Center,
        });
        return panel;
    }

    private static ControlTemplate BuildDashedCardTemplate()
    {
        var template = new ControlTemplate(typeof(Button));
        var border = new FrameworkElementFactory(typeof(Border));
        border.SetValue(Border.CornerRadiusProperty, new CornerRadius(16));
        border.SetValue(Border.BorderThicknessProperty, new Thickness(1));
        border.SetValue(Border.BorderBrushProperty, new SolidColorBrush(Color.FromRgb(0x3A, 0x46, 0x54)));
        border.SetValue(Border.BackgroundProperty, new SolidColorBrush(Color.FromRgb(0x14, 0x1A, 0x21)));
        var presenter = new FrameworkElementFactory(typeof(ContentPresenter));
        presenter.SetValue(HorizontalAlignmentProperty, HorizontalAlignment.Center);
        presenter.SetValue(VerticalAlignmentProperty, VerticalAlignment.Center);
        border.AppendChild(presenter);
        template.VisualTree = border;
        return template;
    }

    private async void AddTv_Click(object sender, RoutedEventArgs e)
    {
        var ip = InputDialog.Ask(this, "Agregar TV por IP",
            "Escribe la dirección IP que aparece en la pantalla de la TV (por ejemplo 192.168.1.50).",
            v => IPAddress.TryParse(v, out _) ? null : "Esa no es una dirección IP válida.", 45);
        if (ip == null)
        {
            return;
        }
        if (!_settings.ManualTvs.Contains(ip))
        {
            _settings.ManualTvs.Add(ip);
            _settings.Save();
        }
        await ScanAsync();
        _selected = _tvs.FirstOrDefault(t => t.Address == ip);
        RenderTvs();
        UpdateCastButton();
    }

    // ---- Casting ----

    private void UpdateCastButton()
    {
        if (_casting != null)
        {
            TxtCastTitle.Text = "Transmitiendo a " + _casting.Name;
            TxtCastDetail.Text = "Tu pantalla se ve en la TV";
            BtnCast.Visibility = Visibility.Collapsed;
            BtnStop.Visibility = Visibility.Visible;
            return;
        }
        BtnStop.Visibility = Visibility.Collapsed;
        BtnCast.Visibility = Visibility.Visible;
        if (_busy)
        {
            BtnCast.IsEnabled = false;
            return;
        }
        if (!NetInfo.IsConnected())
        {
            TxtCastTitle.Text = "Sin conexión de red";
            TxtCastDetail.Text = "Conecta este computador a Wi-Fi o por cable";
            BtnCast.IsEnabled = false;
            return;
        }
        if (_selected == null)
        {
            TxtCastTitle.Text = "Ninguna TV elegida";
            TxtCastDetail.Text = "Elige una TV de la lista";
        }
        else
        {
            TxtCastTitle.Text = _selected.Name;
            TxtCastDetail.Text = _sunshineStatus == SunshineStatus.Ready
                ? "Lista para transmitir"
                : "Primero hay que dejar listo Sunshine";
        }
        BtnCast.IsEnabled = _selected != null && _sunshineStatus == SunshineStatus.Ready;
    }

    private void SetProgress(string title, string detail)
    {
        TxtCastTitle.Text = title;
        TxtCastDetail.Text = detail;
    }

    private async void Cast_Click(object sender, RoutedEventArgs e)
    {
        if (_selected == null || _busy)
        {
            return;
        }
        var tv = _selected;
        _busy = true;
        UpdateCastButton();
        _castCts = new CancellationTokenSource(TimeSpan.FromMinutes(3));
        var ct = _castCts.Token;
        var client = new ReceiverClient(tv.Address, tv.Port);

        try
        {
            SetProgress("Conectando con " + tv.Name, "Pidiéndole a la TV que se conecte…");
            var (status, body) = await client.CastAsync(Environment.MachineName, ct);
            if (status != HttpStatusCode.Accepted && status != HttpStatusCode.OK)
            {
                throw new InvalidOperationException(body.Message ?? $"La TV respondió con error {(int)status}.");
            }

            var pinDone = false;
            while (true)
            {
                await Task.Delay(1000, ct);
                ReceiverInfo? info;
                try
                {
                    info = await client.GetInfoAsync(ct);
                }
                catch (HttpRequestException)
                {
                    continue;
                }
                switch (info?.State)
                {
                    case "streaming":
                        _casting = tv;
                        return;
                    case "idle":
                        throw new InvalidOperationException(info.LastError ?? "La TV no pudo conectarse.");
                    case "pairing" when !pinDone:
                        pinDone = true;
                        await PairAsync(tv, info.Name, ct);
                        break;
                    default:
                        SetProgress("Conectando con " + tv.Name, "La TV se está conectando a este computador…");
                        break;
                }
            }
        }
        catch (OperationCanceledException)
        {
            MessageBox.Show(this, "La TV tardó demasiado en responder.", "Proyecta",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        catch (Exception ex) when (ex is HttpRequestException or InvalidOperationException)
        {
            var message = ex is HttpRequestException
                ? $"No se pudo contactar a {tv.Name} ({tv.Address}). Revisa que la app Proyecta TV esté abierta y en la misma red."
                : ex.Message;
            MessageBox.Show(this, message, "No se pudo transmitir", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            _busy = false;
            _castCts = null;
            RenderTvs();
            UpdateCastButton();
        }
    }

    /// <summary>First connection: the TV shows a PIN, the user types it here, and we hand it to Sunshine.</summary>
    private async Task PairAsync(TvEntry tv, string tvName, CancellationToken ct)
    {
        SetProgress("Emparejando con " + tv.Name, "Mira el PIN que aparece en la TV");
        var pairing = await _sunshine.WaitForPairingRequestAsync(tv.Address, TimeSpan.FromSeconds(20), ct)
                      ?? throw new InvalidOperationException(
                          "Sunshine no recibió la solicitud de la TV. Revisa el firewall de Windows.");

        var pin = InputDialog.Ask(this, "Escribe el PIN de la TV",
            $"La primera vez que usas {tv.Name} con este computador, la TV muestra un PIN de 4 dígitos.",
            v => Regex.IsMatch(v, "^[0-9]{4}$") ? null : "El PIN tiene 4 números.", 4)
            ?? throw new InvalidOperationException("Emparejamiento cancelado.");

        SetProgress("Emparejando con " + tv.Name, "Comprobando el PIN…");
        if (!await _sunshine.SubmitPinAsync(pairing, pin, tvName, ct))
        {
            // A wrong PIN ends this pairing attempt; the TV reports it and goes back to idle
            throw new InvalidOperationException("El PIN no coincide. Vuelve a presionar Transmitir e inténtalo otra vez.");
        }
        SetProgress("Conectando con " + tv.Name, "Emparejado. Iniciando la transmisión…");
    }

    private async void Stop_Click(object sender, RoutedEventArgs e)
    {
        if (_casting == null)
        {
            return;
        }
        var tv = _casting;
        try
        {
            await new ReceiverClient(tv.Address, tv.Port).StopAsync();
        }
        catch (HttpRequestException)
        {
            // The TV is gone; treat it as stopped
        }
        _casting = null;
        RenderTvs();
        UpdateCastButton();
    }

    /// <summary>Notices when the stream was ended from the TV (Back on the remote).</summary>
    private async Task RefreshCastingStateAsync()
    {
        if (_casting == null || _busy)
        {
            return;
        }
        try
        {
            var info = await new ReceiverClient(_casting.Address, _casting.Port).GetInfoAsync();
            if (info?.State != "streaming")
            {
                _casting = null;
                RenderTvs();
                UpdateCastButton();
            }
        }
        catch (HttpRequestException)
        {
            _casting = null;
            RenderTvs();
            UpdateCastButton();
        }
    }

    // ---- Footer ----

    private void UpdateFooter()
    {
        var (network, ip) = NetInfo.Current();
        TxtFooter.Text = $"Nombre del equipo: {Environment.MachineName}      Red actual: {network}      IP: {ip}";
    }
}
