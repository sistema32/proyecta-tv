using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Interop;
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
    // The TVs showing this computer: one, or several at once (Sunshine streams to all of them)
    private readonly List<TvEntry> _castingTo = new();
    private bool _busy;
    private bool _scanning;
    private SunshineStatus _sunshineStatus = SunshineStatus.NotInstalled;
    private CancellationTokenSource? _castCts;
    private string _screenMode = "live";
    private NetworkState? _net;
    private UpdateChecker.Update? _update;
    private DateTime _lastSubnetSearch = DateTime.MinValue;
    // Set when this cast needed a PIN: the name the TV was paired under in Sunshine
    private string? _newPairingName;

    // Global shortcuts while casting: Ctrl+Alt+B (black) and Ctrl+Alt+F (freeze)
    private const int HotkeyBlack = 1;
    private const int HotkeyFreeze = 2;
    private const int HotkeyOverlay = 3;
    private const int HotkeyWhiteboard = 4;
    private const uint ModAlt = 0x1, ModControl = 0x2, ModNoRepeat = 0x4000;
    private const int WmHotkey = 0x0312;

    [DllImport("user32.dll")]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint modifiers, uint vk);

    [DllImport("user32.dll")]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);

    public MainWindow()
    {
        InitializeComponent();
        if (_settings.ManualTvs.Count > 0)
        {
            TvMemory.Migrate(_settings);
            _settings.Save();
        }
        _sunshine = new SunshineManager(_settings);
        TxtVersion.Text = "v" + (typeof(MainWindow).Assembly.GetName().Version?.ToString(3) ?? "0.1.0");
        MenuAllowInput.IsChecked = _settings.AllowRemoteInput;

        SourceInitialized += (_, _) =>
        {
            var handle = new WindowInteropHelper(this).Handle;
            RegisterHotKey(handle, HotkeyBlack, ModControl | ModAlt | ModNoRepeat, 0x42); // B
            RegisterHotKey(handle, HotkeyFreeze, ModControl | ModAlt | ModNoRepeat, 0x46); // F
            RegisterHotKey(handle, HotkeyOverlay, ModControl | ModAlt | ModNoRepeat, 0x54); // T
            RegisterHotKey(handle, HotkeyWhiteboard, ModControl | ModAlt | ModNoRepeat, 0x44); // D
            HwndSource.FromHwnd(handle)?.AddHook(WndProc);
        };
        Closed += (_, _) =>
        {
            // The second Sunshine only lives while this window does
            _second?.Stop();
            var handle = new WindowInteropHelper(this).Handle;
            UnregisterHotKey(handle, HotkeyBlack);
            UnregisterHotKey(handle, HotkeyFreeze);
            UnregisterHotKey(handle, HotkeyOverlay);
            UnregisterHotKey(handle, HotkeyWhiteboard);
            StopKeyListeners();
        };

        _teacherTimer.Tick += async (_, _) => await PollTeacherAsync();
        _castTimer.Tick += async (_, _) => await RefreshCastingStateAsync();
        _castTimer.Start();
        Loaded += async (_, _) =>
        {
            // A virtual monitor left on (Proyecta closed while showing it on a second TV) goes off,
            // unless Sunshine itself manages it (the TV as a second screen)
            if (VirtualDisplay.IsInstalled() && !SunshineManager.ConfiguredToExtend())
            {
                VirtualDisplay.SwitchOff();
            }
            UpdateFooter();
            RenderTvs();
            await RefreshSunshineAsync();
            await ScanAsync();
            _ = CheckForUpdateAsync();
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
            await EndTeacherModeAsync(notifyTv: true);
            // Leave the TVs free when the app is closed
            foreach (var tv in _castingTo.ToList())
            {
                try
                {
                    await new ReceiverClient(tv.Address, tv.Port).StopAsync();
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
            "Si la TV no aparece, usa \"Agregar TV\" con el código de sala o la IP que muestra la TV.\n\n" +
            "Mientras transmites: Ctrl+Alt+B pone la TV en negro y Ctrl+Alt+F congela la imagen.",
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

    private void MenuConfigureTv_Click(object sender, RoutedEventArgs e) =>
        new ConfigureTvWindow(this, _selected).ShowDialog();

    private void Overlay_Click(object sender, RoutedEventArgs e) => OpenOverlay();

    // ---- Teacher mode: students ask this computer, not the TV ----

    private TvEntry? _teacherTv;
    private readonly DispatcherTimer _teacherTimer = new() { Interval = TimeSpan.FromSeconds(3) };
    /// <summary>While casting: notices the TV's own menu (freeze, black, stop) within seconds.</summary>
    private readonly DispatcherTimer _castTimer = new() { Interval = TimeSpan.FromSeconds(3) };
    private bool _refreshingCast;
    private bool _screenChanging;
    private TeacherRequestWindow? _teacherAsk;
    private bool _teacherPolling;

    private async void MenuTeacher_Click(object sender, RoutedEventArgs e)
    {
        if (_teacherTv != null)
        {
            await EndTeacherModeAsync(notifyTv: true);
            return;
        }
        MenuTeacher.IsChecked = false;
        if (_selected == null)
        {
            MessageBox.Show(this, "Elige primero la TV de la sala.", "Modo profesor", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        var tv = _selected;
        var known = TvMemory.Find(_settings.KnownTvs, tv.Id, tv.Address);
        try
        {
            var (status, body) = await new ReceiverClient(tv.Address, tv.Port)
                .TeacherAsync("claim", Environment.MachineName, known?.FileToken);
            if (status != HttpStatusCode.OK)
            {
                MessageBox.Show(this, (string?)body["message"] ?? $"La TV respondió con error {(int)status}.",
                    "Modo profesor", MessageBoxButton.OK, MessageBoxImage.Warning);
                return;
            }
            if ((string?)body["token"] is { } token)
            {
                if (known == null)
                {
                    known = new KnownTv { Id = tv.Id ?? "", Name = tv.Name, Address = tv.Address, Port = tv.Port, Manual = tv.Manual };
                    _settings.KnownTvs.Add(known);
                }
                known.FileToken = token;
                _settings.Save();
            }
            _teacherTv = tv;
            MenuTeacher.IsChecked = true;
            _teacherTimer.Start();
            MessageBox.Show(this, $"Modo profesor activo en {tv.Name}. Cuando un estudiante pida mostrar su pantalla, " +
                                  "la solicitud aparecerá aquí. Mientras esta app esté abierta, la TV no le pregunta a nadie más.",
                "Modo profesor", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            MessageBox.Show(this, ReceiverClient.ExplainFailure(ex, tv.Name, tv.Address), "Modo profesor",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            UpdateCastButton();
        }
    }

    private async Task EndTeacherModeAsync(bool notifyTv)
    {
        var tv = _teacherTv;
        _teacherTv = null;
        _teacherTimer.Stop();
        MenuTeacher.IsChecked = false;
        _teacherAsk?.Close();
        if (notifyTv && tv != null)
        {
            try
            {
                await new ReceiverClient(tv.Address, tv.Port).TeacherAsync("release", Environment.MachineName);
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
                // The TV ends it by itself when this computer stops checking in
            }
        }
    }

    private async Task PollTeacherAsync()
    {
        if (_teacherTv is not { } tv || _teacherPolling)
        {
            return;
        }
        _teacherPolling = true;
        try
        {
            var client = new ReceiverClient(tv.Address, tv.Port);
            var status = await client.GetTeacherStatusAsync();
            if (status is not { Teacher: true })
            {
                await EndTeacherModeAsync(notifyTv: false);
                MessageBox.Show(this, $"{tv.Name} ya no está en modo profesor con este computador.", "Modo profesor",
                    MessageBoxButton.OK, MessageBoxImage.Information);
                return;
            }
            var request = status.Requests?.FirstOrDefault();
            if (request == null)
            {
                _teacherAsk?.Close();
                return;
            }
            if (_teacherAsk?.RequestId == request.Id)
            {
                return;
            }
            _teacherAsk?.Close();
            _teacherAsk = new TeacherRequestWindow(this, tv, request, async accept =>
            {
                try
                {
                    await client.TeacherAsync(accept ? "accept" : "reject", Environment.MachineName, id: request.Id);
                    if (accept)
                    {
                        // The student's screen replaces this computer's
                        _castingTo.RemoveAll(c => SameTv(c, tv));
                        SyncKeyListeners();
                        RenderTvs();
                        UpdateCastButton();
                    }
                }
                catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
                {
                    // The request expires on the TV by itself
                }
            });
            _teacherAsk.Closed += (_, _) => _teacherAsk = null;
            _teacherAsk.Show();
            Activate();
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
        {
            // Try again on the next tick
        }
        finally
        {
            _teacherPolling = false;
        }
    }

    private WhiteboardWindow? _whiteboard;

    private void Whiteboard_Click(object sender, RoutedEventArgs e) => ToggleWhiteboard();

    /// <summary>Ctrl+Alt+D: drawing over the screen, on and off.</summary>
    private void ToggleWhiteboard()
    {
        if (_whiteboard != null)
        {
            _whiteboard.Close();
            return;
        }
        _whiteboard = new WhiteboardWindow();
        _whiteboard.Closed += (_, _) => _whiteboard = null;
        _whiteboard.Show();
    }

    /// <summary>The countdown and message window, for the TV this computer casts to, or the one chosen.</summary>
    private void OpenOverlay()
    {
        var tv = _castingTo.FirstOrDefault() ?? _selected;
        if (tv == null)
        {
            MessageBox.Show(this, "Elige primero la TV.", "Temporizador y aviso", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        if (OwnedWindows.OfType<OverlayWindow>().FirstOrDefault() is { } open)
        {
            open.Activate();
            return;
        }
        // Not modal: the teacher keeps working while it is open
        new OverlayWindow(this, tv, _settings).Show();
    }

    private void MenuTvApps_Click(object sender, RoutedEventArgs e) => new TvAppsWindow(this).ShowDialog();

    // ---- Only one window on the TV (with the TV as a second screen) ----

    private IntPtr _soloWindow;
    private byte[]? _soloPlacement;

    private void MenuSoloWindow_Click(object sender, RoutedEventArgs e)
    {
        if (!SunshineManager.ConfiguredToExtend())
        {
            if (MessageBox.Show(this,
                    "Para mostrar solo una ventana, la TV tiene que ser una segunda pantalla (extender). " +
                    "¿La eliges ahora en «Elegir la pantalla que se muestra»?",
                    "Mostrar solo una ventana", MessageBoxButton.YesNo, MessageBoxImage.Information) == MessageBoxResult.Yes)
            {
                MenuDisplay_Click(sender, e);
            }
            return;
        }
        var picker = new WindowPickerWindow(this, _soloWindow);
        if (picker.ShowDialog() != true || picker.Chosen is not { } chosen)
        {
            return;
        }
        EndSoloWindow();
        _soloWindow = chosen;
        ApplySoloWindow();
    }

    /// <summary>While casting: keeps the chosen window on the virtual monitor, which the TV shows.</summary>
    private void ApplySoloWindow()
    {
        if (_soloWindow == IntPtr.Zero || _castingTo.Count == 0)
        {
            return;
        }
        if (!WindowMover.Exists(_soloWindow))
        {
            _soloWindow = IntPtr.Zero;
            _soloPlacement = null;
            return;
        }
        // The virtual monitor is on only while Sunshine streams it
        if (VirtualDisplay.Bounds() is { } area && !WindowMover.IsInside(_soloWindow, area))
        {
            _soloPlacement ??= WindowMover.Placement(_soloWindow);
            WindowMover.MoveTo(_soloWindow, area);
        }
    }

    /// <summary>Puts the window back where it was and forgets it.</summary>
    private void EndSoloWindow()
    {
        if (_soloWindow != IntPtr.Zero && _soloPlacement != null && WindowMover.Exists(_soloWindow))
        {
            WindowMover.Restore(_soloWindow, _soloPlacement);
        }
        _soloWindow = IntPtr.Zero;
        _soloPlacement = null;
    }

    private void MenuDiagnostics_Click(object sender, RoutedEventArgs e) =>
        new DiagnosticsWindow(this, _sunshine, _settings).ShowDialog();

    private async void MenuDisplay_Click(object sender, RoutedEventArgs e)
    {
        if (_sunshineStatus != SunshineStatus.Ready)
        {
            MessageBox.Show(this, "Primero hay que dejar listo Sunshine.", "Elegir pantalla",
                MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        var picker = new DisplayPickerWindow(this, _sunshine);
        var accepted = picker.ShowDialog() == true;
        if (picker.InstallRequested)
        {
            await InstallSecondScreenAsync();
            return;
        }
        if (!accepted || picker.Chosen == null
            || string.Equals(picker.Chosen, SunshineManager.ConfiguredDisplay(), StringComparison.OrdinalIgnoreCase)
               && picker.Extend == SunshineManager.ConfiguredToExtend())
        {
            return;
        }
        TxtSunshine.Text = "Cambiando la pantalla (acepta el permiso de administrador)…";
        var code = picker.Extend
            ? await SunshineManager.RunElevatedAsync("--set-display", picker.Chosen, "extend")
            : await SunshineManager.RunElevatedAsync("--set-display", picker.Chosen.Length == 0 ? "auto" : picker.Chosen);
        if (code != 0)
        {
            MessageBox.Show(this, "No se pudo cambiar la pantalla. Hace falta aceptar el permiso de administrador.",
                "Elegir pantalla", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        await Task.Delay(1500);
        await RefreshSunshineAsync();
    }

    /// <summary>Installs the virtual monitor, keeps it off until a cast, then reopens the picker.</summary>
    private async Task InstallSecondScreenAsync()
    {
        TxtSunshine.Text = "Instalando la segunda pantalla (acepta el permiso de administrador)…";
        var code = await SunshineManager.RunElevatedAsync("--install-vdd");
        // Windows turns a new monitor on: off until the TV uses it, so the mouse does not get lost
        VirtualDisplay.SwitchOff();
        await RefreshSunshineAsync();
        if (code != 0)
        {
            MessageBox.Show(this, code == -1
                    ? "Hace falta aceptar el permiso de administrador para instalar la segunda pantalla."
                    : "No se pudo instalar la segunda pantalla. Puede que Windows o el antivirus hayan bloqueado " +
                      "el driver, o que TI no permita instalar drivers en este computador.",
                "Segunda pantalla", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }
        // Sunshine needs a moment after restarting to list the new screen
        await Task.Delay(4000);
        MenuDisplay_Click(this, new RoutedEventArgs());
    }

    // ---- Updates ----

    private async Task CheckForUpdateAsync()
    {
        var current = typeof(MainWindow).Assembly.GetName().Version ?? new Version(0, 1, 0);
        _update = await UpdateChecker.CheckAsync(_settings, current);
        if (_update != null)
        {
            BtnUpdate.Content = "Nueva versión " + _update.Version;
            BtnUpdate.Visibility = Visibility.Visible;
        }
    }

    private void Update_Click(object sender, RoutedEventArgs e)
    {
        if (_update != null)
        {
            Process.Start(new ProcessStartInfo(_update.Url) { UseShellExecute = true });
        }
    }

    // ---- Network warnings ----

    private void UpdateNetworkWarning()
    {
        if (_net is { Connected: true, Category: NetworkCategory.Public })
        {
            TxtNetWarning.Text = $"Windows trata la red «{(_net.Name.Length > 0 ? _net.Name : _net.Label)}» como pública " +
                                 "y bloquea la búsqueda de TVs. Si es la red de tu colegio u hogar, cámbiala a privada.";
            BtnNetFix.Visibility = Visibility.Visible;
            NetWarning.Visibility = Visibility.Visible;
        }
        else
        {
            NetWarning.Visibility = Visibility.Collapsed;
        }
    }

    private async void NetFix_Click(object sender, RoutedEventArgs e)
    {
        if (_net == null || _net.InterfaceIndex < 0)
        {
            return;
        }
        BtnNetFix.IsEnabled = false;
        var code = await SunshineManager.RunElevatedAsync("--set-private", _net.InterfaceIndex.ToString());
        BtnNetFix.IsEnabled = true;
        if (code != 0)
        {
            MessageBox.Show(this,
                "No se pudo cambiar el tipo de red. Hace falta aceptar el permiso de administrador; " +
                "en equipos administrados por el colegio, puede que solo TI pueda cambiarlo.",
                "Red pública", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        UpdateFooter();
        await ScanAsync();
    }

    // ---- Black / freeze ----

    private IntPtr WndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (msg == WmHotkey && wParam.ToInt32() == HotkeyWhiteboard)
        {
            ToggleWhiteboard();
            handled = true;
        }
        else if (msg == WmHotkey && wParam.ToInt32() == HotkeyOverlay)
        {
            OpenOverlay();
            Activate();
            handled = true;
        }
        else if (msg == WmHotkey && _castingTo.Count > 0)
        {
            var id = wParam.ToInt32();
            _ = ToggleScreenAsync(id == HotkeyBlack ? "black" : "freeze");
            handled = true;
        }
        return IntPtr.Zero;
    }

    private async void Black_Click(object sender, RoutedEventArgs e) => await ToggleScreenAsync("black");

    private async void Freeze_Click(object sender, RoutedEventArgs e) => await ToggleScreenAsync("freeze");

    /// <summary>Pressing the same button again goes back to the live picture.</summary>
    private async Task ToggleScreenAsync(string mode)
    {
        if (_castingTo.Count == 0)
        {
            return;
        }
        var target = _screenMode == mode ? "live" : mode;
        _screenChanging = true;
        var errors = new List<string>();
        var anyOk = false;
        foreach (var tv in _castingTo.ToList())
        {
            var error = await SetScreenOnAsync(tv, target);
            if (error == null)
            {
                anyOk = true;
            }
            else
            {
                errors.Add(error);
            }
        }
        if (anyOk)
        {
            _screenMode = target;
        }
        _screenChanging = false;
        if (errors.Count > 0)
        {
            MessageBox.Show(this, string.Join("\n\n", errors), "Proyecta", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        UpdateCastButton();
    }

    /// <summary>Sets black, freeze or live on one TV; returns the error to show, or null.</summary>
    private static async Task<string?> SetScreenOnAsync(TvEntry tv, string mode)
    {
        try
        {
            var (status, body) = await new ReceiverClient(tv.Address, tv.Port).SetScreenAsync(mode);
            return status == HttpStatusCode.OK ? null
                : $"{tv.Name}: " + (body.Message ?? $"la TV respondió con error {(int)status}.");
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            return ReceiverClient.ExplainFailure(ex, tv.Name, tv.Address);
        }
    }

    private bool IsCasting(TvEntry tv) => _castingTo.Any(c => SameTv(c, tv));

    private bool IsCasting(KnownTv tv) =>
        _castingTo.Any(c => tv.Id != "" && c.Id == tv.Id || c.Address == tv.Address);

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
            var announced = await TvDiscovery.ScanAsync(TimeSpan.FromSeconds(3));
            var known = _settings.KnownTvs;
            var save = false;

            // TVs added by hand that never answered yet: ask them for their id and name
            foreach (var k in known.Where(k => k.Manual && k.Id == "" && announced.All(a => a.Address != k.Address)).ToList())
            {
                try
                {
                    var info = await new ReceiverClient(k.Address, k.Port).GetInfoAsync();
                    if (info != null)
                    {
                        save |= TvMemory.Update(k, info.Id, info.Name, k.Address, k.Port);
                        announced.Add(new TvEntry(info.Name, k.Address, k.Port, info.Id, true));
                    }
                }
                catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
                {
                    // Offline: still listed so the user sees it
                }
            }

            // Known TVs that were not announced may have a new address: look for them by id.
            // The whole network is searched at most every two minutes; their last address every time.
            var missing = TvMemory.Missing(known, announced);
            if (missing.Count > 0)
            {
                var wholeNetwork = DateTime.UtcNow - _lastSubnetSearch > TimeSpan.FromMinutes(2);
                if (wholeNetwork)
                {
                    _lastSubnetSearch = DateTime.UtcNow;
                    TxtScan.Text = "Buscando TVs que cambiaron de dirección…";
                }
                var found = await TvLocator.FindAsync(missing, wholeNetwork ? NetInfo.Current().Ip : null);
                foreach (var (id, (address, name)) in found)
                {
                    announced.Add(new TvEntry(name, address, ReceiverClient.DefaultPort, id, false));
                }
            }

            _tvs = TvMemory.Merge(known, announced, out var changed);
            if (save || changed)
            {
                _settings.Save();
            }
            _selected = _selected == null
                ? TvMemory.Preselect(_tvs)
                : _tvs.FirstOrDefault(t => SameTv(t, _selected)) ?? _selected;
            UpdateCastButton();
            TxtScan.Text = _tvs.Count == 0
                ? "No se encontraron TVs. Si la TV muestra un código de sala, usa «Agregar TV»."
                : $"{_tvs.Count} encontrada(s)";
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
                IsChecked = _selected != null && SameTv(_selected, tv),
                Tag = tv,
                Content = BuildCardContent(tv),
                Opacity = tv.Online ? 1 : 0.6,
                ContextMenu = BuildCardMenu(tv),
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
            Text = tv?.Name ?? "Agregar TV",
            FontSize = 15,
            FontWeight = FontWeights.SemiBold,
            Foreground = Brushes.White,
            Margin = new Thickness(0, 12, 0, 0),
            TextAlignment = TextAlignment.Center,
            TextTrimming = TextTrimming.CharacterEllipsis,
            MaxWidth = 160,
        });
        var detail = tv == null ? "Con su IP o código de sala"
            : IsCasting(tv) ? "Transmitiendo"
            : !tv.Online ? "No responde"
            : tv.Paired ? "Emparejada · " + tv.Address
            : tv.Address;
        panel.Children.Add(new TextBlock
        {
            Text = detail,
            FontSize = 12,
            Foreground = tv != null && IsCasting(tv)
                ? new SolidColorBrush(Color.FromRgb(0x3D, 0xDC, 0x84))
                : (Brush)FindResource("TextSoft"),
            Margin = new Thickness(0, 4, 0, 0),
            TextAlignment = TextAlignment.Center,
        });
        return panel;
    }

    /// <summary>The same TV: same receiver id, or same address when one of them has no id yet.</summary>
    private static bool SameTv(TvEntry a, TvEntry b) =>
        !string.IsNullOrEmpty(a.Id) && !string.IsNullOrEmpty(b.Id) ? a.Id == b.Id : a.Address == b.Address;

    private ContextMenu? BuildCardMenu(TvEntry tv)
    {
        var known = TvMemory.Find(_settings.KnownTvs, tv.Id, tv.Address);
        var menu = new ContextMenu();
        if (IsCasting(tv))
        {
            var stopHere = new MenuItem { Header = "Dejar de transmitir en esta TV" };
            stopHere.Click += async (_, _) => await StopOnAsync(tv);
            menu.Items.Add(stopHere);
        }
        if (known != null)
        {
            var forget = new MenuItem { Header = "Olvidar esta TV" };
            forget.Click += async (_, _) => await ForgetTvAsync(known);
            menu.Items.Add(forget);
        }
        return menu.Items.Count > 0 ? menu : null;
    }

    /// <summary>
    /// Removes a TV from this computer's list and unpairs it in Sunshine, so it asks for the PIN again.
    /// </summary>
    internal async Task<bool> ForgetTvAsync(KnownTv tv)
    {
        if (IsCasting(tv))
        {
            MessageBox.Show(this, "Deja de transmitir a esta TV antes de olvidarla.", "Olvidar TV",
                MessageBoxButton.OK, MessageBoxImage.Information);
            return false;
        }
        var name = string.IsNullOrEmpty(tv.Name) ? tv.Address : tv.Name;
        var text = tv.Paired
            ? $"¿Olvidar {name}? Saldrá de esta lista y la próxima vez que transmitas a ella tendrás que escribir el PIN de nuevo."
            : $"¿Quitar {name} de esta lista?";
        if (MessageBox.Show(this, text, "Olvidar TV", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes)
        {
            return false;
        }
        var note = "";
        if (tv.Paired)
        {
            try
            {
                var removed = await _sunshine.UnpairTvAsync(tv.SunshineName, tv.Name);
                if (removed == 0)
                {
                    note = "Sunshine no tenía esta TV en su lista de equipos emparejados.";
                }
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
                note = "No se pudo avisar a Sunshine, así que la TV podría conectarse sin PIN. " +
                       "Vuelve a intentarlo cuando Sunshine esté listo.";
            }
        }
        _settings.KnownTvs.Remove(tv);
        _settings.Save();
        if (_selected != null && (_selected.Id == tv.Id && tv.Id != "" || _selected.Address == tv.Address))
        {
            _selected = null;
        }
        if (note != "")
        {
            MessageBox.Show(this, note, "Olvidar TV", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        await ScanAsync();
        RenderTvs();
        UpdateCastButton();
        return true;
    }

    private void MenuInventory_Click(object sender, RoutedEventArgs e)
    {
        var version = typeof(MainWindow).Assembly.GetName().Version ?? new Version(0, 1, 0);
        new InventoryWindow(this, () =>
        {
            // The TVs on the network plus every TV this computer knows
            var list = _tvs.ToList();
            foreach (var k in _settings.KnownTvs.Where(k => !list.Any(t => t.Address == k.Address)))
            {
                list.Add(new TvEntry(k.Name, k.Address, k.Port, k.Id, k.Manual, k.Paired, k.LastUsed, false));
            }
            return list;
        }, version).ShowDialog();
    }

    private async void MenuKnownTvs_Click(object sender, RoutedEventArgs e)
    {
        new KnownTvsWindow(this, _settings.KnownTvs).ShowDialog();
        await ScanAsync();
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
        var text = InputDialog.Ask(this, "Agregar TV",
            "Escribe el código de sala que aparece en la TV (por ejemplo K7-4F) o su dirección IP (por ejemplo 192.168.1.50).",
            v => TvConfig.ResolveTarget(v, out var error) == null ? error : null, 45);
        var ip = text == null ? null : TvConfig.ResolveTarget(text, out _);
        if (ip == null)
        {
            return;
        }
        // Tell the user right away if the TV cannot be reached
        try
        {
            await new ReceiverClient(ip).GetInfoAsync();
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            MessageBox.Show(this, ReceiverClient.ExplainFailure(ex, "La TV", ip) +
                                  "\n\nLa TV quedó en la lista; puedes volver a intentarlo cuando esté lista.",
                "Agregar TV", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        var existing = _settings.KnownTvs.FirstOrDefault(k => k.Address == ip);
        if (existing == null)
        {
            _settings.KnownTvs.Add(new KnownTv { Address = ip, Name = ip, Manual = true });
        }
        else
        {
            existing.Manual = true;
        }
        _settings.Save();
        await ScanAsync();
        _selected = _tvs.FirstOrDefault(t => t.Address == ip);
        RenderTvs();
        UpdateCastButton();
    }

    // ---- Casting ----

    private void UpdateCastButton()
    {
        BtnFiles.IsEnabled = _selected != null && _selected.Online && !_busy;
        BtnOverlay.IsEnabled = _selected != null && _selected.Online && !_busy;
        TxtCastButton.Text = "Transmitir";
        if (_castingTo.Count > 0)
        {
            var names = _castingTo.Select(t => t.Name).ToList();
            var many = names.Count > 1;
            TxtCastTitle.Text = "Transmitiendo a " + (many
                ? string.Join(", ", names.Take(names.Count - 1)) + " y " + names[^1]
                : names[0]);
            TxtCastDetail.Text = _screenMode switch
            {
                "black" => many ? "Las TVs están en negro" : "La TV está en negro",
                "freeze" => many ? "La imagen de las TVs está congelada" : "La imagen de la TV está congelada",
                _ => many ? "Tu pantalla se ve en las TVs" : "Tu pantalla se ve en la TV",
            };
            BtnBlack.Content = _screenMode == "black" ? "Mostrar" : "Pantalla negra";
            BtnFreeze.Content = _screenMode == "freeze" ? "Reanudar" : "Congelar";
            BtnStop.Content = many ? "Detener en todas" : "Detener";
            BtnStop.Visibility = Visibility.Visible;
            ScreenButtons.Visibility = Visibility.Visible;
            // Another TV chosen in the list: offer to show this computer there too
            var other = _selected != null && !IsCasting(_selected) ? _selected : null;
            BtnCast.Visibility = other != null ? Visibility.Visible : Visibility.Collapsed;
            // Or the extended desktop there (the virtual monitor, through a second Sunshine)
            BtnCastOther.Visibility = other != null && VirtualDisplay.IsInstalled() && !SunshineManager.ConfiguredToExtend()
                ? Visibility.Visible : Visibility.Collapsed;
            if (other != null)
            {
                TxtCastOther.Text = "Mostrar la otra pantalla en " + other.Name;
                BtnCastOther.IsEnabled = !_busy && other.Online;
            }
            if (other != null)
            {
                TxtCastButton.Text = "Mostrar también en " + other.Name;
                BtnCast.IsEnabled = !_busy && other.Online;
            }
            return;
        }
        _screenMode = "live";
        // Not casting any more: the window shown alone goes back to its place, the second
        // Sunshine ends
        EndSoloWindow();
        _otherTvs.Clear();
        _second?.Stop();
        BtnCastOther.Visibility = Visibility.Collapsed;
        ScreenButtons.Visibility = Visibility.Collapsed;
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
            TxtCastDetail.Text = _sunshineStatus != SunshineStatus.Ready ? "Primero hay que dejar listo Sunshine"
                : !_selected.Online ? "No responde: revisa que esté encendida y con Proyecta TV abierta"
                : _selected.Paired ? "Emparejada: lista para transmitir"
                : "Lista para transmitir";
        }
        BtnCast.IsEnabled = _selected != null && _sunshineStatus == SunshineStatus.Ready;
    }

    // ---- Showing files ----

    private async void Files_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Elige fotos, PDF o videos para mostrar en la TV",
            Multiselect = true,
            Filter = ShowFiles.DialogFilter,
        };
        if (dialog.ShowDialog(this) == true)
        {
            await ShowFilesAsync(dialog.FileNames);
        }
    }

    private void Window_DragOver(object sender, DragEventArgs e)
    {
        e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) ? DragDropEffects.Copy : DragDropEffects.None;
        e.Handled = true;
    }

    private async void Window_Drop(object sender, DragEventArgs e)
    {
        if (e.Data.GetData(DataFormats.FileDrop) is string[] paths)
        {
            await ShowFilesAsync(paths.Where(System.IO.File.Exists));
        }
    }

    private async Task ShowFilesAsync(IEnumerable<string> paths)
    {
        if (_selected == null || _busy)
        {
            MessageBox.Show(this, "Elige primero la TV donde quieres mostrar los archivos.", "Mostrar archivos",
                MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }
        var tv = _selected;
        var files = ShowFiles.Check(paths, p => new System.IO.FileInfo(p).Length, out var error);
        if (error != null)
        {
            MessageBox.Show(this, error, "Mostrar archivos", MessageBoxButton.OK,
                files.Count == 0 ? MessageBoxImage.Warning : MessageBoxImage.Information);
        }
        if (files.Count == 0)
        {
            return;
        }
        if (IsCasting(tv))
        {
            if (MessageBox.Show(this, $"Para mostrar archivos en {tv.Name} hay que dejar de transmitir la pantalla ahí. ¿Detener la transmisión?",
                    "Mostrar archivos", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes)
            {
                return;
            }
            await StopOnAsync(tv);
            // Give the TV a moment to go back to its home screen
            await Task.Delay(1500);
        }
        new ShowFilesWindow(this, tv, _settings, files).ShowDialog();
    }

    private void SetProgress(string title, string detail)
    {
        TxtCastTitle.Text = title;
        TxtCastDetail.Text = detail;
    }

    private async void Cast_Click(object sender, RoutedEventArgs e) => await CastToAsync(other: false);

    /// <summary>The other screen on the chosen TV, through the second Sunshine.</summary>
    private async void CastOther_Click(object sender, RoutedEventArgs e) => await CastToAsync(other: true);

    private SecondScreen? _second;
    /// <summary>The TVs showing the other screen (through the second Sunshine).</summary>
    private readonly HashSet<string> _otherTvs = new(StringComparer.OrdinalIgnoreCase);

    private async Task CastToAsync(bool other)
    {
        if (_selected == null || _busy)
        {
            return;
        }
        var tv = _selected;
        var sunshine = _sunshine;
        var port = SunshineManager.DefaultPort;
        if (other)
        {
            _second ??= new SecondScreen(_settings);
            string? virtualId = null;
            try
            {
                virtualId = VirtualDisplay.IsInstalled() ? await _sunshine.GetVirtualDisplayIdAsync() : null;
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
            }
            SetProgress("Preparando la otra pantalla", "Abriendo una segunda transmisión en este computador…");
            var problem = await _second.StartAsync(SunshineManager.ConfiguredToExtend(), virtualId);
            if (problem != null)
            {
                MessageBox.Show(this, problem, "Mostrar la otra pantalla", MessageBoxButton.OK, MessageBoxImage.Information);
                UpdateCastButton();
                return;
            }
            sunshine = _second.Manager;
            port = SecondScreen.Port;
        }
        _busy = true;
        UpdateCastButton();
        _castCts = new CancellationTokenSource(TimeSpan.FromMinutes(3));
        var ct = _castCts.Token;
        var client = new ReceiverClient(tv.Address, tv.Port);

        try
        {
            SetProgress("Conectando con " + tv.Name, "Pidiéndole a la TV que se conecte…");
            var (status, body) = await client.CastAsync(Environment.MachineName, ct, port);
            if (status != HttpStatusCode.Accepted && status != HttpStatusCode.OK)
            {
                throw new InvalidOperationException(body.Message ?? $"La TV respondió con error {(int)status}.");
            }
            if (_castingTo.Count == 0)
            {
                _screenMode = "live";
            }
            _newPairingName = null;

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
                        if (other)
                        {
                            _otherTvs.Add(tv.Address);
                        }
                        RememberCast(tv, info);
                        await OfferAppsAsync(tv, 0);
                        // The other TVs are in black or frozen: the new one joins in the same mode
                        if (_screenMode != "live")
                        {
                            await SetScreenOnAsync(tv, _screenMode);
                        }
                        return;
                    case "idle":
                        throw new InvalidOperationException(info.LastError ?? "La TV no pudo conectarse.");
                    case "pairing" when !pinDone:
                        pinDone = true;
                        await PairAsync(tv, info, ct, sunshine);
                        break;
                    case "waiting_approval":
                        SetProgress("Esperando aprobación", $"Otro computador se está mostrando en {tv.Name}. " +
                                                            "Quien esté frente a la TV debe aceptar con el control remoto " +
                                                            "(o el profesor, si la sala usa el modo profesor).");
                        break;
                    default:
                        SetProgress("Conectando con " + tv.Name, "La TV se está conectando a este computador…");
                        break;
                }
            }
        }
        catch (OperationCanceledException ex)
        {
            // Our 3-minute limit, or a single request that got no answer at all
            var message = ct.IsCancellationRequested
                ? "La TV tardó demasiado en responder."
                : ReceiverClient.ExplainFailure(ex, tv.Name, tv.Address);
            MessageBox.Show(this, message, "No se pudo transmitir", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        catch (Exception ex) when (ex is HttpRequestException or InvalidOperationException)
        {
            var message = ex is HttpRequestException
                ? ReceiverClient.ExplainFailure(ex, tv.Name, tv.Address)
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
    private async Task PairAsync(TvEntry tv, ReceiverInfo info, CancellationToken ct, SunshineManager? sunshine = null)
    {
        var _sunshine = sunshine ?? this._sunshine;
        SetProgress("Emparejando con " + tv.Name, "Mira el PIN que aparece en la TV");
        var pairing = await _sunshine.WaitForPairingRequestAsync(tv.Address, TimeSpan.FromSeconds(20), ct)
                      ?? throw new InvalidOperationException(
                          "Sunshine no recibió la solicitud de la TV. Revisa el firewall de Windows.");

        var pin = InputDialog.Ask(this, "Escribe el PIN de la TV",
            $"La primera vez que usas {tv.Name} con este computador, la TV muestra un PIN de 4 dígitos.",
            v => Regex.IsMatch(v, "^[0-9]{4}$") ? null : "El PIN tiene 4 números.", 4)
            ?? throw new InvalidOperationException("Emparejamiento cancelado.");

        SetProgress("Emparejando con " + tv.Name, "Comprobando el PIN…");
        // The TV's id goes in the name so Sunshine can tell apart TVs with the same name
        var pairingName = SunshineManager.PairingName(info.Name, info.Id);
        if (!await _sunshine.SubmitPinAsync(pairing, pin, pairingName, ct))
        {
            // A wrong PIN ends this pairing attempt; the TV reports it and goes back to idle
            throw new InvalidOperationException("El PIN no coincide. Vuelve a presionar Transmitir e inténtalo otra vez.");
        }
        _newPairingName = pairingName;
        // If the TV had been paired before (and forgot this computer), drop its old entry
        _ = _sunshine.RemoveOlderPairingsAsync(pairingName);
        SetProgress("Conectando con " + tv.Name, "Emparejado. Iniciando la transmisión…");
    }

    // ---- Slide keys from the TV remote (and phones) ----

    private readonly Dictionary<string, CancellationTokenSource> _keyListeners = new();

    /// <summary>Collects slide keys from every TV this computer casts to, and stops for the others.</summary>
    private void SyncKeyListeners()
    {
        var wanted = _castingTo.Select(t => $"{t.Address}:{t.Port}").ToHashSet();
        foreach (var key in _keyListeners.Keys.Where(k => !wanted.Contains(k)).ToList())
        {
            _keyListeners[key].Cancel();
            _keyListeners.Remove(key);
        }
        foreach (var tv in _castingTo)
        {
            var key = $"{tv.Address}:{tv.Port}";
            if (_keyListeners.ContainsKey(key))
            {
                continue;
            }
            var cts = new CancellationTokenSource();
            _keyListeners[key] = cts;
            var client = new ReceiverClient(tv.Address, tv.Port);
            _ = Task.Run(async () =>
            {
                await SlideKeys.ListenAsync(client.WaitKeysAsync, SlideKeys.Press, cts.Token);
                await Dispatcher.InvokeAsync(() =>
                {
                    if (_keyListeners.TryGetValue(key, out var c) && c == cts)
                    {
                        _keyListeners.Remove(key);
                    }
                });
            });
        }
    }

    private void StopKeyListeners()
    {
        foreach (var cts in _keyListeners.Values)
        {
            cts.Cancel();
        }
        _keyListeners.Clear();
    }

    /// <summary>The TV is showing this computer: remember it as paired and as the last one used.</summary>
    private void RememberCast(TvEntry tv, ReceiverInfo info)
    {
        var known = TvMemory.RecordCast(_settings.KnownTvs, tv, info.Id, info.Name, DateTime.Now);
        if (_newPairingName != null)
        {
            known.SunshineName = _newPairingName;
            _newPairingName = null;
        }
        _settings.Save();
        var casting = tv with { Paired = true, LastUsed = known.LastUsed, Id = string.IsNullOrEmpty(info.Id) ? tv.Id : info.Id };
        _castingTo.RemoveAll(c => SameTv(c, tv));
        _castingTo.Add(casting);
        SyncKeyListeners();
        _tvs = TvMemory.Order(_tvs.Select(t => SameTv(t, tv) ? casting : t));
        _selected = casting;
    }

    private async void Stop_Click(object sender, RoutedEventArgs e)
    {
        foreach (var tv in _castingTo.ToList())
        {
            await StopOnAsync(tv, refresh: false);
        }
        RenderTvs();
        UpdateCastButton();
    }

    /// <summary>Stops showing this computer on one TV; the others keep going.</summary>
    private async Task StopOnAsync(TvEntry tv, bool refresh = true)
    {
        try
        {
            await new ReceiverClient(tv.Address, tv.Port).StopAsync();
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            // The TV is gone; treat it as stopped
        }
        _castingTo.RemoveAll(c => SameTv(c, tv));
        SyncKeyListeners();
        if (refresh)
        {
            RenderTvs();
            UpdateCastButton();
        }
    }

    private long _lastAppRequest;

    /// <summary>Sends the TV the names of the apps IT allows to open from it (nothing when none).</summary>
    private static async Task OfferAppsAsync(TvEntry tv, long done)
    {
        var apps = TvApps.Load();
        if (apps.Count == 0 && done == 0)
        {
            return;
        }
        try
        {
            await new ReceiverClient(tv.Address, tv.Port).SetAppsAsync(apps.Select(a => a.Name), done);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            // The next check tries again
        }
    }

    /// <summary>Someone at the TV asked for an app on the list: open it here, as this user.</summary>
    private async Task OpenAppFromTvAsync(TvEntry tv, AppRequestInfo request)
    {
        _lastAppRequest = request.Id;
        var opened = TvApps.Open(TvApps.Load(), request.Name);
        TxtCastDetail.Text = opened
            ? $"Se abrió «{request.Name}» desde {tv.Name}."
            : $"{tv.Name} pidió «{request.Name}», que no está en la lista de apps de este computador.";
        await OfferAppsAsync(tv, request.Id);
    }

    /// <summary>Notices when a stream was ended from a TV (Back on the remote).</summary>
    private async Task RefreshCastingStateAsync()
    {
        if (_castingTo.Count == 0 || _busy || _refreshingCast)
        {
            return;
        }
        _refreshingCast = true;
        try
        {
            await RefreshCastingStateOnceAsync();
        }
        finally
        {
            _refreshingCast = false;
        }
    }

    private async Task RefreshCastingStateOnceAsync()
    {
        var changed = false;
        var screens = new List<string>();
        foreach (var tv in _castingTo.ToList())
        {
            try
            {
                var info = await new ReceiverClient(tv.Address, tv.Port).GetInfoAsync();
                if (info?.State == "streaming")
                {
                    screens.Add(info.Screen ?? "live");
                    if (info.AppRequest is { } request && request.Id != _lastAppRequest)
                    {
                        await OpenAppFromTvAsync(tv, request);
                    }
                    continue;
                }
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
                // Gone: no longer showing this computer
            }
            _castingTo.RemoveAll(c => SameTv(c, tv));
            changed = true;
        }
        ApplySoloWindow();
        // Frozen or blacked out with the TV's remote: the buttons here follow, when every TV agrees
        var screen = ReceiverClient.CommonScreen(screens);
        if (screen != null && screen != _screenMode && !_busy && !_screenChanging)
        {
            _screenMode = screen;
            changed = true;
        }
        if (changed)
        {
            SyncKeyListeners();
            RenderTvs();
            UpdateCastButton();
        }
    }

    // ---- Footer ----

    private void UpdateFooter()
    {
        _net = NetInfo.Current();
        TxtFooter.Text = $"Nombre del equipo: {Environment.MachineName}      Red: {_net.Label}      IP: {_net.Ip}";
        UpdateNetworkWarning();
    }
}
