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
    private bool _adding;
    private int _lastIndex = -1;
    // Local paths of the files on the TV, in the TV's order (for thumbnails)
    private readonly List<string> _shown = new();
    private readonly StackPanel _thumbs = new() { Orientation = Orientation.Horizontal };
    private readonly ScrollViewer _thumbsScroll = new()
    {
        HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
        VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
        Margin = new Thickness(0, 12, 0, 0),
        Visibility = Visibility.Collapsed,
    };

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
        _thumbsScroll.Content = _thumbs;
        Body.Children.Add(_thumbsScroll);
        // Files dropped on the window while showing are added to the slideshow
        AllowDrop = true;
        Drop += async (_, e) =>
        {
            if (e.Data.GetData(DataFormats.FileDrop) is string[] dropped)
            {
                await AddFilesAsync(dropped);
            }
        };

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
        try
        {
            if (await UploadAsync(_files, interval, append: false) is not { } session)
            {
                return;
            }
            _session = session;
            _shown.AddRange(_files.Select(f => f.Path));
            _showing = true;
            _progress.Visibility = Visibility.Collapsed;
            _status.Text = $"Se está mostrando en {_tv.Name}. También puedes usar las flechas del control remoto.";
            ShowingButtons();
            _poll.Start();
            await PollAsync();
        }
        catch (OperationCanceledException) when (_cts.IsCancellationRequested)
        {
            // Window closed
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or IOException)
        {
            Fail(Explain(ex));
        }
    }

    private string Explain(Exception ex) => ex is IOException io && ex is not HttpRequestException
        ? "No se pudo leer el archivo: " + io.Message
        : ReceiverClient.ExplainFailure(ex, _tv.Name, _tv.Address);

    private void ShowingButtons()
    {
        SetButtons();
        AddButton("Agregar…", async (_, _) => await PickMoreAsync());
        AddButton("Anterior", async (_, _) => await ControlAsync("prev"));
        AddButton("Pausa", async (_, _) => await ControlAsync("pause"));
        AddButton("Siguiente", async (_, _) => await ControlAsync("next"), primary: true);
        AddButton("Terminar", async (_, _) =>
        {
            await ControlAsync("stop");
            Close();
        });
    }

    /// <summary>
    /// Announces the files, sends those the TV does not have yet and starts them (a new slideshow,
    /// or the end of the one on screen). Returns the upload session, or null after showing why not.
    /// </summary>
    private async Task<string?> UploadAsync(List<(string Path, long Size)> files, int interval, bool append)
    {
        var known = TvMemory.Find(_settings.KnownTvs, _tv.Id, _tv.Address);
        _status.Foreground = Soft;
        _status.Text = known?.FileToken == null
            ? $"Esperando que alguien acepte en {_tv.Name} con el control remoto…"
            : "Preparando…";
        // The TV keeps recent files by their fingerprint: showing the same ones again starts at once
        var hashes = new List<string?>();
        foreach (var f in files)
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
            files.Select(f => (Path.GetFileName(f.Path), f.Size)), interval, known?.FileToken, _cts.Token, hashes, append);
        if (status != HttpStatusCode.OK)
        {
            Report((string?)body["message"] ?? $"La TV respondió con error {(int)status}.", append);
            return null;
        }
        var session = (string?)body["session"] ?? "";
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

        var have = ReceiverClient.AlreadyOnTv(body);
        long total = Math.Max(1, files.Sum(f => f.Size)), before = 0;
        _progress.Value = 0;
        _progress.Visibility = Visibility.Visible;
        for (var i = 0; i < files.Count; i++)
        {
            var (path, size) = files[i];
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
                _status.Text = $"Enviando {index + 1} de {files.Count}: {Path.GetFileName(path)} ({(int)(100.0 * sent / size)} %)";
            });
            var (up, upBody) = await _client.UploadFileAsync(session, i, path, progress, _cts.Token);
            if (up != HttpStatusCode.OK)
            {
                Report(upBody.Message ?? $"La TV no aceptó {Path.GetFileName(path)} (error {(int)up}).", append);
                return null;
            }
            before += size;
        }
        _progress.Visibility = Visibility.Collapsed;

        var (started, startBody) = await _client.ShowControlAsync(session, "start", _cts.Token);
        if (started != HttpStatusCode.OK)
        {
            Report(startBody.Message ?? $"La TV respondió con error {(int)started}.", append);
            return null;
        }
        return session;
    }

    /// <summary>A failure before the slideshow ends the window; while showing, it is only reported.</summary>
    private void Report(string message, bool whileShowing)
    {
        if (!whileShowing)
        {
            Fail(message);
            return;
        }
        _progress.Visibility = Visibility.Collapsed;
        _status.Foreground = ErrorBrush;
        _status.Text = message;
    }

    private async Task PickMoreAsync()
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Agregar a la presentación",
            Multiselect = true,
            Filter = ShowFiles.DialogFilter,
        };
        if (dialog.ShowDialog(this) == true)
        {
            await AddFilesAsync(dialog.FileNames);
        }
    }

    /// <summary>Sends more files to the slideshow on screen; the TV goes to the first new one.</summary>
    public async Task AddFilesAsync(IEnumerable<string> paths)
    {
        if (!_showing || _adding)
        {
            return;
        }
        var files = ShowFiles.Check(paths, p => new FileInfo(p).Length, out var error);
        if (error != null)
        {
            MessageBox.Show(this, error, "Agregar archivos", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        if (files.Count == 0)
        {
            return;
        }
        _adding = true;
        try
        {
            if (await UploadAsync(files, 0, append: true) != null)
            {
                _shown.AddRange(files.Select(f => f.Path));
                _status.Foreground = Soft;
                _status.Text = $"Se agregaron {files.Count} archivo(s).";
                await PollAsync();
            }
        }
        catch (OperationCanceledException) when (_cts.IsCancellationRequested)
        {
            // Window closed
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or IOException)
        {
            Report(Explain(ex), true);
        }
        finally
        {
            _adding = false;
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
            if (!_adding)
            {
                _status.Foreground = Soft;
                _status.Text = $"Diapositiva {show.Index + 1} de {show.Count}" + (show.Paused ? " · en pausa" : "");
            }
            UpdateThumbnails(show);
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

    // ---- Thumbnails: click one to go to that slide ----

    private void UpdateThumbnails(ShowInfo show)
    {
        var slides = show.Slides ?? new List<int[]>();
        if (slides.Count != _thumbs.Children.Count)
        {
            _thumbs.Children.Clear();
            for (var i = 0; i < slides.Count; i++)
            {
                var file = slides[i].Length > 0 ? slides[i][0] : 0;
                var page = slides[i].Length > 1 ? slides[i][1] : 0;
                var name = show.Files != null && file < show.Files.Count ? show.Files[file] : "";
                var path = file < _shown.Count ? _shown[file] : null;
                _thumbs.Children.Add(Thumbnail(i, path, name, page));
            }
            _thumbsScroll.Visibility = slides.Count > 1 ? Visibility.Visible : Visibility.Collapsed;
        }
        for (var i = 0; i < _thumbs.Children.Count; i++)
        {
            if (_thumbs.Children[i] is Button { Content: Border b })
            {
                b.BorderBrush = i == show.Index ? Accent : System.Windows.Media.Brushes.Transparent;
            }
        }
        if (show.Index != _lastIndex && show.Index < _thumbs.Children.Count)
        {
            _lastIndex = show.Index;
            ((FrameworkElement)_thumbs.Children[show.Index]).BringIntoView();
        }
    }

    private static readonly System.Windows.Media.Brush Accent =
        new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(0x2E, 0x7D, 0xF6));

    private Button Thumbnail(int index, string? path, string name, int page)
    {
        var ext = Path.GetExtension(name).TrimStart('.').ToLowerInvariant();
        UIElement inside;
        if (path != null && ShowFiles.Pictures.Contains("." + ext))
        {
            var image = new System.Windows.Controls.Image { Stretch = System.Windows.Media.Stretch.UniformToFill };
            try
            {
                var bmp = new System.Windows.Media.Imaging.BitmapImage();
                bmp.BeginInit();
                bmp.UriSource = new Uri(path);
                bmp.DecodePixelWidth = 160;
                bmp.CacheOption = System.Windows.Media.Imaging.BitmapCacheOption.OnLoad;
                bmp.EndInit();
                image.Source = bmp;
                inside = image;
            }
            catch (Exception e) when (e is IOException or NotSupportedException or UriFormatException or InvalidOperationException)
            {
                inside = ThumbText(name);
            }
        }
        else
        {
            inside = ThumbText(ext == "pdf" ? $"PDF\npág. {page + 1}" : ShowFiles.Videos.Contains("." + ext) ? "▶ Video" : name);
        }
        var grid = new Grid();
        grid.Children.Add(inside);
        grid.Children.Add(new TextBlock
        {
            Text = (index + 1).ToString(),
            Foreground = System.Windows.Media.Brushes.White,
            Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromArgb(0xAA, 0, 0, 0)),
            FontSize = 11,
            Padding = new Thickness(5, 1, 5, 1),
            HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Bottom,
        });
        var border = new Border
        {
            Width = 104,
            Height = 64,
            BorderThickness = new Thickness(3),
            BorderBrush = System.Windows.Media.Brushes.Transparent,
            Background = FieldBg,
            Child = grid,
            ClipToBounds = true,
        };
        var b = new Button
        {
            Content = border,
            Margin = new Thickness(0, 0, 6, 0),
            Padding = new Thickness(0),
            BorderThickness = new Thickness(0),
            Background = System.Windows.Media.Brushes.Transparent,
            Cursor = Cursors.Hand,
            ToolTip = name + (ext == "pdf" ? $" · página {page + 1}" : ""),
            Focusable = false,
        };
        b.Click += async (_, _) => await GoToAsync(index);
        return b;
    }

    private static TextBlock ThumbText(string text) => new()
    {
        Text = text,
        Foreground = Soft,
        FontSize = 12,
        TextAlignment = TextAlignment.Center,
        TextTrimming = TextTrimming.CharacterEllipsis,
        HorizontalAlignment = HorizontalAlignment.Center,
        VerticalAlignment = VerticalAlignment.Center,
        Margin = new Thickness(4),
    };

    private async Task GoToAsync(int index)
    {
        if (_session == null || !_showing)
        {
            return;
        }
        try
        {
            var (status, body) = await _client.ShowControlAsync(_session, "goto", _cts.Token, index);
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
