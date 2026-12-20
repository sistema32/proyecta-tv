using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>The TVs this computer remembers: paired ones and those added by hand, last used first.</summary>
public sealed class KnownTvsWindow : DarkDialog
{
    private readonly List<KnownTv> _known;
    private readonly StackPanel _list = new() { Margin = new Thickness(0, 10, 0, 0) };

    public KnownTvsWindow(MainWindow owner, List<KnownTv> known) : base(owner, "TVs usadas y emparejadas", 540)
    {
        _known = known;
        Body.Children.Add(Paragraph("Las TVs emparejadas no piden PIN. Si olvidas una, saldrá de esta lista " +
                                    "y la próxima vez tendrás que escribir el PIN de nuevo."));
        Body.Children.Add(new ScrollViewer
        {
            Content = _list,
            MaxHeight = 380,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
        });
        AddButton("Cerrar", (_, _) => Close(), primary: true);
        Render(owner);
    }

    private void Render(MainWindow owner)
    {
        _list.Children.Clear();
        var now = DateTime.Now;
        var ordered = _known.OrderByDescending(k => k.LastUsed ?? DateTime.MinValue)
            .ThenBy(k => k.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
        if (ordered.Count == 0)
        {
            _list.Children.Add(Paragraph("Todavía no has transmitido a ninguna TV desde este computador."));
            return;
        }
        foreach (var k in ordered)
        {
            var row = new Grid { Margin = new Thickness(0, 8, 0, 0) };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var text = new StackPanel();
            text.Children.Add(new TextBlock
            {
                Text = string.IsNullOrEmpty(k.Name) ? k.Address : k.Name,
                FontSize = 15,
                FontWeight = FontWeights.SemiBold,
                TextTrimming = TextTrimming.CharacterEllipsis,
            });
            var parts = new List<string> { k.Paired ? "Emparejada" : "Agregada a mano" };
            parts.Add(k.LastUsed is { } last ? "última vez " + TvMemory.When(last, now) : "sin transmitir todavía");
            parts.Add(k.Address);
            text.Children.Add(new TextBlock
            {
                Text = string.Join(" · ", parts),
                FontSize = 12,
                Foreground = k.Paired ? OkBrush : Soft,
                Margin = new Thickness(0, 2, 0, 0),
            });
            row.Children.Add(text);

            var forget = new Button
            {
                Style = (Style)Application.Current.FindResource("PillButton"),
                Content = "Olvidar",
                Background = new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40)),
                VerticalAlignment = VerticalAlignment.Center,
            };
            forget.Click += async (_, _) =>
            {
                if (await owner.ForgetTvAsync(k))
                {
                    Render(owner);
                }
            };
            Grid.SetColumn(forget, 1);
            row.Children.Add(forget);
            _list.Children.Add(row);
        }
    }
}
