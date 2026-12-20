using System.Net;
using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// Puts a countdown or a short message for the room on a TV, on top of whatever it shows:
/// this computer's screen, files, or the TV's home screen.
/// </summary>
public sealed class OverlayWindow : DarkDialog
{
    private static readonly int[] Minutes = { 1, 3, 5, 10, 15, 30 };
    private static readonly string[] DurationLabels = { "15 segundos", "1 minuto", "5 minutos", "Hasta quitarlo (1 hora)" };
    private static readonly int[] Durations = { 15, 60, 300, 3600 };

    private readonly TvEntry _tv;
    private readonly AppSettings _settings;
    private readonly ReceiverClient _client;
    private readonly TextBox _custom = Field("", 3);
    private readonly TextBox _message = Field("", OverlayLimits.MaxMessage);
    private readonly ComboBox _duration = Choice(DurationLabels, keepLabel: null);
    private readonly TextBlock _status;
    private readonly CancellationTokenSource _cts = new();
    private bool _busy;

    public OverlayWindow(Window owner, TvEntry tv, AppSettings settings)
        : base(owner, "Temporizador y aviso en " + tv.Name, 520)
    {
        _tv = tv;
        _settings = settings;
        _client = new ReceiverClient(tv.Address, tv.Port);

        Body.Children.Add(Paragraph("Se ve arriba en la TV, encima de lo que muestre. Al terminar el tiempo la TV " +
                                    "muestra «¡Tiempo!» y suena una vez."));
        Body.Children.Add(Label("Temporizador"));
        var presets = new WrapPanel();
        foreach (var m in Minutes)
        {
            var b = SmallButton(m == 1 ? "1 min" : $"{m} min");
            var seconds = m * 60;
            b.Click += async (_, _) => await SendAsync(seconds, null);
            presets.Children.Add(b);
        }
        Body.Children.Add(presets);

        var custom = new DockPanel { Margin = new Thickness(0, 8, 0, 0) };
        var start = SmallButton("Iniciar");
        start.Click += async (_, _) => await StartCustomAsync();
        DockPanel.SetDock(start, Dock.Right);
        custom.Children.Add(start);
        custom.Children.Add(new TextBlock { Text = "Otro (minutos):", Foreground = Soft, FontSize = 13, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 8, 0) });
        _custom.Width = 70;
        _custom.HorizontalAlignment = HorizontalAlignment.Left;
        custom.Children.Add(_custom);
        Body.Children.Add(custom);

        Body.Children.Add(Label("Aviso (hasta 140 letras)"));
        Body.Children.Add(_message);
        Body.Children.Add(Label("Se muestra durante"));
        _duration.SelectedIndex = 1;
        Body.Children.Add(_duration);

        _status = Paragraph("", 14);
        Body.Children.Add(_status);

        AddButton("Quitar todo", async (_, _) => await SendAsync(0, ""));
        AddButton("Cerrar", (_, _) => Close());
        AddButton("Mostrar aviso", async (_, _) => await SendMessageAsync(), primary: true);
        Closed += (_, _) => _cts.Cancel();
    }

    private Button SmallButton(string text)
    {
        var b = new Button
        {
            Style = (Style)Application.Current.FindResource("PillButton"),
            Content = text,
            Margin = new Thickness(0, 4, 8, 4),
            MinWidth = 72,
        };
        b.Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(0x2A, 0x34, 0x40));
        return b;
    }

    private async Task StartCustomAsync()
    {
        if (!int.TryParse(_custom.Text.Trim(), out var m) || m < 1 || m > OverlayLimits.MaxTimerSeconds / 60)
        {
            Show("Escribe los minutos, de 1 a 180.", error: true);
            return;
        }
        await SendAsync(m * 60, null);
    }

    private async Task SendMessageAsync()
    {
        var text = _message.Text.Trim();
        if (text.Length == 0)
        {
            Show("Escribe el aviso primero.", error: true);
            return;
        }
        await SendAsync(null, text);
    }

    private async Task SendAsync(int? timerSeconds, string? message)
    {
        if (_busy)
        {
            return;
        }
        _busy = true;
        var known = TvMemory.Find(_settings.KnownTvs, _tv.Id, _tv.Address);
        Show(known?.FileToken == null ? $"Enviando… si la TV lo pregunta, acepta en {_tv.Name} con el control remoto." : "Enviando…");
        try
        {
            var duration = Durations[Math.Max(0, _duration.SelectedIndex)];
            var (status, body) = await _client.SetOverlayAsync(Environment.MachineName, known?.FileToken,
                timerSeconds, message, duration, _cts.Token);
            if (status != HttpStatusCode.OK)
            {
                Show((string?)body["message"] ?? $"La TV respondió con error {(int)status}.", error: true);
                return;
            }
            if ((string?)body["token"] is { } token)
            {
                if (known == null)
                {
                    known = new KnownTv { Id = _tv.Id ?? "", Name = _tv.Name, Address = _tv.Address, Port = _tv.Port, Manual = _tv.Manual };
                    _settings.KnownTvs.Add(known);
                }
                known.FileToken = token;
                _settings.Save();
            }
            Show(OverlayLimits.Describe((int?)body["timerLeft"] ?? 0, (string?)body["message"] ?? ""));
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            if (!_cts.IsCancellationRequested)
            {
                Show(ReceiverClient.ExplainFailure(ex, _tv.Name, _tv.Address), error: true);
            }
        }
        finally
        {
            _busy = false;
        }
    }

    private void Show(string text, bool error = false)
    {
        _status.Text = text;
        _status.Foreground = error ? ErrorBrush : Soft;
    }
}
