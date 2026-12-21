using System.IO;
using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Microsoft.Win32;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// The school's TVs for IT: version, state, hours of use and the last week's use, with a copy as a
/// spreadsheet and a shortcut to configure each one. Lists the TVs found on the network and the ones
/// this computer knows.
/// </summary>
public sealed class InventoryWindow : DarkDialog
{
    private readonly Func<IReadOnlyList<TvEntry>> _tvs;
    private readonly Version _version;
    private readonly Grid _grid = new() { Margin = new Thickness(0, 10, 0, 0) };
    private readonly TextBlock _summary;
    private List<InventoryRow> _rows = new();
    private readonly Dictionary<string, TvEntry> _entries = new();
    private static readonly string[] Headers = { "TV", "IP", "Versión", "Estado", "Horario", "Uso 7 días", "Pantalla dividida", "" };

    public InventoryWindow(Window owner, Func<IReadOnlyList<TvEntry>> tvs, Version version)
        : base(owner, "Inventario de TVs", 900)
    {
        _tvs = tvs;
        _version = version;
        Body.Children.Add(Paragraph("Las TVs que este computador encuentra en la red y las que ya conoce. El uso se cuenta " +
                                    "en cada TV y no se envía a Internet."));
        _summary = Paragraph("", 8);
        Body.Children.Add(_summary);
        Body.Children.Add(new ScrollViewer { Content = _grid, MaxHeight = 440, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        AddButton("Copiar como planilla…", (_, _) => Export());
        AddButton("Actualizar", async (_, _) => await LoadAsync());
        AddButton("Cerrar", (_, _) => Close(), primary: true);
        Loaded += async (_, _) => await LoadAsync();
    }

    private async Task LoadAsync()
    {
        _summary.Text = "Consultando las TVs…";
        var tvs = _tvs();
        var tasks = tvs.Select(async tv =>
        {
            _entries[tv.Address] = tv;
            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4));
                var info = await new ReceiverClient(tv.Address, tv.Port).GetInfoAsync(cts.Token);
                return new InventoryRow(info?.Name ?? tv.Name, tv.Address, info?.Version ?? "anterior a 0.5",
                    Inventory.StateLabel(info?.State, true), Inventory.ScheduleLabel(info?.Schedule),
                    info?.Usage?.Casts ?? 0, info?.Usage?.Minutes ?? 0, info?.Usage?.Shows ?? 0, tv.LastUsed, true,
                    info?.Decoders?.Avc ?? -1);
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
            {
                return new InventoryRow(tv.Name, tv.Address, "?", Inventory.StateLabel(null, false), "?", 0, 0, 0, tv.LastUsed, false);
            }
        });
        _rows = (await Task.WhenAll(tasks)).OrderBy(r => r.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
        Render();
        var outdated = _rows.Count(r => r.IsOutdated(_version));
        _summary.Text = $"{_rows.Count} TV(s), {_rows.Count(r => r.Online)} responden" +
                        (outdated > 0 ? $", {outdated} con una versión anterior a la de este computador ({_version.ToString(3)})." : ".");
    }

    private void Render()
    {
        _grid.Children.Clear();
        _grid.RowDefinitions.Clear();
        _grid.ColumnDefinitions.Clear();
        foreach (var w in new[] { 2.2, 1.3, 1.0, 1.4, 1.4, 1.8, 1.1, 1.0 })
        {
            _grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(w, GridUnitType.Star) });
        }
        AddRow(Headers.Select(h => (UIElement)Cell(h, Soft, bold: true)).ToArray());
        foreach (var r in _rows)
        {
            var configure = new Button
            {
                Style = (Style)Application.Current.FindResource("PillButton"),
                Content = "Configurar",
                FontSize = 12,
                Padding = new Thickness(8, 3, 8, 3),
                Background = new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40)),
                IsEnabled = r.Online,
            };
            var row = r;
            configure.Click += (_, _) =>
            {
                _entries.TryGetValue(row.Address, out var tv);
                new ConfigureTvWindow(this, tv).ShowDialog();
            };
            AddRow(
                Cell(r.Name, Brushes.White),
                Cell(r.Address, Soft),
                Cell(r.Version, r.IsOutdated(_version) ? ErrorBrush : Soft),
                Cell(r.State, r.Online ? Soft : ErrorBrush),
                Cell(r.Schedule, Soft),
                Cell(r.Online ? $"{r.Casts} transm., {r.Minutes} min, {r.Shows} present." : "", Soft),
                Cell(Inventory.SplitLabel(r.Decoders), Soft),
                configure);
        }
    }

    private void AddRow(params UIElement[] cells)
    {
        var row = _grid.RowDefinitions.Count;
        _grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        for (var i = 0; i < cells.Length; i++)
        {
            Grid.SetRow(cells[i], row);
            Grid.SetColumn(cells[i], i);
            _grid.Children.Add(cells[i]);
        }
    }

    private static TextBlock Cell(string text, Brush color, bool bold = false) => new()
    {
        Text = text,
        Foreground = color,
        FontSize = 13,
        FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal,
        Margin = new Thickness(0, 5, 10, 5),
        TextTrimming = TextTrimming.CharacterEllipsis,
        VerticalAlignment = VerticalAlignment.Center,
    };

    private void Export()
    {
        var dialog = new SaveFileDialog
        {
            Title = "Guardar inventario",
            FileName = $"inventario-tvs-{DateTime.Now:yyyy-MM-dd}.csv",
            Filter = "Planilla (CSV)|*.csv",
        };
        if (dialog.ShowDialog(this) == true)
        {
            // With a BOM so Excel reads the accents
            File.WriteAllText(dialog.FileName, Inventory.ToCsv(_rows), new System.Text.UTF8Encoding(true));
        }
    }
}
