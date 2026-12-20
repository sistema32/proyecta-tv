using System.IO;
using System.Net;
using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// Sends pictures, PDF files and videos to a TV and then works as its remote control:
/// previous, pause, next and end. Arrow keys and Page Up / Page Down (presentation clickers) work too.
/// </summary>
public sealed class ShowFilesWindow : DarkDialog
{
    private static readonly string[] IntervalLabels = { "Con el control o desde aquí", "Cada 5 segundos", "Cada 10 segundos", "Cada 30 segundos" };
    private static readonly int[] Intervals = { 0, 5, 10, 30 };

    private readonly TvEntry _tv;
    private readonly AppSettings _settings;
    private readonly ReceiverClient _client;
    private readonly List<(string Path, long Size)> _files;
    private readonly ComboBox _interval = Choice(IntervalLabels, keepLabel: null);
    private readonly TextBlock _status;
    private readonly ProgressBar _progress = new() { Height = 8, Margin = new Thickness(0, 12, 0, 0), Maximum = 1, Visibility = Visibility.Collapsed };
    private readonly DispatcherTimer _poll = new() { Interval = TimeSpan.FromSeconds(2) };
    private readonly CancellationTokenSource _cts = new();
    private string? _session;
    private bool _showing;

    public ShowFilesWindow(Window owner, TvEntry tv, AppSettings settings, List<(string Path, long Size)> files)
        : base(owner, "Mostrar archivos en " + tv.Name, 520)
    {
        _tv = tv;
        _settings = settings;
        _files = files;
        _client = new ReceiverClient(tv.Address, tv.Port);

        var total = files.Sum(f => f.Size);
        Body.Children.Add(Paragraph($"{files.Count} archivo(s), {ShowFiles.Size(total)}. Cada página de un PDF " +
                                    "se muestra como una diapositiva."));
        var list = new StackPanel();
        foreach (var (path, size) in files)
        {
            list.Children.Add(new TextBlock
            {
                Text = $"{Path.GetFileName(path)}  ·  {ShowFiles.Size(size)}",
                Foreground = Soft,
                FontSize = 13,
                Margin = new Thickness(0, 3, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis,
            });
        }
        Body.Children.Add(new ScrollViewer { Content = list, MaxHeight = 180, Margin = new Thickness(0, 8, 0, 0), VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        Body.Children.Add(Label("Pasar a la siguiente"));
        _interval.SelectedIndex = 0;
        Body.Children.Add(_interval);
        _status = Paragraph("", 14);
        Body.Children.Add(_status);
        Body.Children.Add(_progress);

        AddButton("Cancelar", (_, _) => Close());
        AddButton("Enviar", async (_, _) => await SendAsync(), primary: true);

        _poll.Tick += async (_, _) => await PollAsync();
        PreviewKeyDown += OnKey;
        Closed += (_, _) =>
        {
            _poll.Stop();
            _cts.Cancel();
        };
    }

    private async Task SendAsync()
    {
        SetButtons();
        AddButton("Cancelar", (_, _) => Close());
        _interval.IsEnabled = false;
        var interval = Intervals[Math.Max(0, _interval.SelectedIndex)];
        var known = TvMemory.Find(_settings.KnownTvs, _tv.Id, _tv.Address);

        try
        {
            _status.Text = known?.FileToken == null
                ? $"Esperando que alguien acepte en {_tv.Name} con el control remoto…"
                : "Preparando…";
            // The TV keeps recent files by their fingerprint: showing the same ones again starts at once
            var hashes = new List<string?>();
            foreach (var f in _files)
            {
                try
                {
                    hashes.Add(await ReceiverClient.Sha256Async(f.Path, _cts.Token));
                }
                catch (IOException)
                {
                    hashes.Add(null);
                }
            }
            var (status, body) = await _client.StartShowAsync(Environment.MachineName,
                _files.Select(f => (Path.GetFileName(f.Path), f.Size)), interval, known?.FileToken, _cts.Token, hashes);
            if (status != HttpStatusCode.OK)
            {
                Fail((string?)body["message"] ?? $"La TV respondió con error {(int)status}.");
                return;
            }
            _session = (string?)body["session"];
            if ((string?)body["token"] is { } token)
            {
                // Accepted on the TV: next time it will not ask
                if (known == null)
                {
                    known = new KnownTv { Id = _tv.Id ?? "", Name = _tv.Name, Address = _tv.Address, Port = _tv.Port, Manual = _tv.Manual };
                    _settings.KnownTvs.Add(known);
                }
                known.FileToken = token;
                _settings.Save();
            }

            long total = _files.Sum(f => f.Size), before = 0;
            _progress.Visibility = Visibility.Visible;
            var have = ReceiverClient.AlreadyOnTv(body);
            for (var i = 0; i < _files.Count; i++)
            {
                var (path, size) = _files[i];
                if (have.Contains(i))
                {
                    // Already on the TV from a recent show
                    before += size;
                    continue;
                }
                var index = i;
                var start = before;
                var progress = new Progress<long>(sent =>
                {
                    _progress.Value = (start + sent) / (double)total;
                    _status.Text = $"Enviando {index + 1} de {_files.Count}: {Path.GetFileName(path)} ({(int)(100.0 * sent / size)} %)";
                });
                var (up, upBody) = await _client.UploadFileAsync(_session!, i, path, progress, _cts.Token);
                if (up != HttpStatusCode.OK)
                {
                    Fail(upBody.Message ?? $"La TV no aceptó {Path.GetFileName(path)} (error {(int)up}).");
                    return;
                }
                before += size;
            }

            var (started, startBody) = await _client.ShowControlAsync(_session!, "start", _cts.Token);
            if (started != HttpStatusCode.OK)
            {
                Fail(startBody.Message ?? $"La TV respondió con error {(int)started}.");
                return;
            }
            _showing = true;
            _progress.Visibility = Visibility.Collapsed;
            _status.Text = $"Se está mostrando en {_tv.Name}. También puedes usar las flechas del control remoto.";
            SetButtons();
            AddButton("Anterior", async (_, _) => await ControlAsync("prev"));
            AddButton("Pausa", async (_, _) => await ControlAsync("pause"));
            AddButton("Siguiente", async (_, _) => await ControlAsync("next"), primary: true);
            AddButton("Terminar", async (_, _) =>
            {
                await ControlAsync("stop");
                Close();
            });
            _poll.Start();
        }
        catch (OperationCanceledException) when (_cts.IsCancellationRequested)
        {
            // Window closed
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or IOException)
        {
            Fail(ex is IOException io && ex is not HttpRequestException
                ? "No se pudo leer el archivo: " + io.Message
                : ReceiverClient.ExplainFailure(ex, _tv.Name, _tv.Address));
        }
    }

    private void Fail(string message)
    {
        _progress.Visibility = Visibility.Collapsed;
        _status.Foreground = ErrorBrush;
        _status.Text = message;
        SetButtons();
        AddButton("Cerrar", (_, _) => Close(), primary: true);
    }

    private void SetButtons() => Buttons.Children.Clear();

    private async Task ControlAsync(string action)
    {
        if (_session == null || !_showing)
        {
            return;
        }
        try
        {
            var (status, body) = await _client.ShowControlAsync(_session, action, _cts.Token);
            if (status == HttpStatusCode.Conflict)
            {
                Ended();
            }
            else if (status != HttpStatusCode.OK)
            {
                _status.Text = body.Message ?? $"La TV respondió con error {(int)status}.";
            }
            else
            {
                await PollAsync();
            }
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            _status.Text = ReceiverClient.ExplainFailure(ex, _tv.Name, _tv.Address);
        }
    }

    /// <summary>Shows which slide the TV is on, and notices when the slideshow ended on the TV.</summary>
    private async Task PollAsync()
    {
        try
        {
            var info = await _client.GetInfoAsync(_cts.Token);
            if (info?.Show is not { Mine: true } show)
            {
                Ended();
                return;
            }
            _status.Foreground = Soft;
            _status.Text = $"Diapositiva {show.Index + 1} de {show.Count}" + (show.Paused ? " · en pausa" : "");
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
        {
            // Keep the last status; the next poll tries again
        }
    }

    private void Ended()
    {
        if (!_showing)
        {
            return;
        }
        _showing = false;
        _poll.Stop();
        _status.Foreground = Soft;
        _status.Text = "La presentación terminó en la TV.";
        SetButtons();
        AddButton("Cerrar", (_, _) => Close(), primary: true);
    }

    private async void OnKey(object sender, KeyEventArgs e)
    {
        if (!_showing)
        {
            return;
        }
        var action = e.Key switch
        {
            Key.Right or Key.PageDown or Key.Down or Key.Space => "next",
            Key.Left or Key.PageUp or Key.Up or Key.Back => "prev",
            _ => null,
        };
        if (action != null)
        {
            e.Handled = true;
            await ControlAsync(action);
        }
    }
}
