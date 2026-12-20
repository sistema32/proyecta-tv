using System.Windows;
using System.Windows.Controls;
using System.Windows.Ink;
using System.Windows.Input;
using System.Windows.Media;

namespace ProyectaPC;

/// <summary>
/// A transparent layer over the whole main screen to draw, highlight and erase on top of
/// anything (Ctrl+Alt+D). It is drawn on this computer, so every TV showing it sees it too.
/// </summary>
public sealed class WhiteboardWindow : Window
{
    private static readonly (string Name, Color Color)[] Pens =
    {
        ("Rojo", Color.FromRgb(0xE5, 0x48, 0x4D)),
        ("Azul", Color.FromRgb(0x2E, 0x7D, 0xF6)),
        ("Verde", Color.FromRgb(0x2F, 0xB8, 0x72)),
        ("Negro", Color.FromRgb(0x11, 0x11, 0x11)),
    };

    private readonly InkCanvas _ink = new()
    {
        // Almost transparent, so the mouse draws here instead of clicking what is under it
        Background = new SolidColorBrush(Color.FromArgb(0x01, 0, 0, 0)),
    };
    private readonly List<Button> _tools = new();

    public WhiteboardWindow()
    {
        Title = "Pizarra";
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        Topmost = true;
        ShowInTaskbar = false;
        ResizeMode = ResizeMode.NoResize;
        Left = 0;
        Top = 0;
        Width = SystemParameters.PrimaryScreenWidth;
        Height = SystemParameters.PrimaryScreenHeight;

        var root = new Grid();
        root.Children.Add(_ink);

        var bar = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(0, 12, 0, 0),
        };
        var barBorder = new Border
        {
            Background = new SolidColorBrush(Color.FromArgb(0xEE, 0x17, 0x1E, 0x26)),
            CornerRadius = new CornerRadius(14),
            Padding = new Thickness(8),
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(0, 12, 0, 0),
            Child = bar,
        };
        foreach (var (name, color) in Pens)
        {
            var c = color;
            bar.Children.Add(Tool(name, new SolidColorBrush(c), b => UsePen(b, c, 4, false)));
        }
        bar.Children.Add(Tool("Resaltar", new SolidColorBrush(Color.FromRgb(0xFF, 0xD4, 0x3B)),
            b => UsePen(b, Color.FromRgb(0xFF, 0xD4, 0x3B), 22, true)));
        bar.Children.Add(Tool("Borrar", null, b =>
        {
            Select(b);
            _ink.EditingMode = InkCanvasEditingMode.EraseByStroke;
        }));
        bar.Children.Add(Tool("Limpiar", null, _ => _ink.Strokes.Clear(), selectable: false));
        bar.Children.Add(Tool("Cerrar (Esc)", null, _ => Close(), selectable: false));
        root.Children.Add(barBorder);
        Content = root;

        UsePen(_tools[0], Pens[0].Color, 4, false);
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape)
            {
                Close();
            }
            else if (e.Key == Key.Z && Keyboard.Modifiers == ModifierKeys.Control && _ink.Strokes.Count > 0)
            {
                _ink.Strokes.RemoveAt(_ink.Strokes.Count - 1);
            }
        };
        Loaded += (_, _) => Activate();
    }

    private Button Tool(string label, Brush? swatch, Action<Button> click, bool selectable = true)
    {
        var content = new StackPanel { Orientation = Orientation.Horizontal };
        if (swatch != null)
        {
            content.Children.Add(new Border
            {
                Width = 16,
                Height = 16,
                CornerRadius = new CornerRadius(8),
                Background = swatch,
                Margin = new Thickness(0, 0, 6, 0),
                VerticalAlignment = VerticalAlignment.Center,
            });
        }
        content.Children.Add(new TextBlock { Text = label, Foreground = Brushes.White, FontSize = 14, VerticalAlignment = VerticalAlignment.Center });
        var b = new Button
        {
            Content = content,
            Padding = new Thickness(12, 7, 12, 7),
            Margin = new Thickness(3, 0, 3, 0),
            Background = new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40)),
            BorderThickness = new Thickness(2),
            BorderBrush = Brushes.Transparent,
            Focusable = false,
            Cursor = Cursors.Hand,
        };
        b.Click += (_, _) => click(b);
        if (selectable)
        {
            _tools.Add(b);
        }
        return b;
    }

    private void Select(Button b)
    {
        foreach (var t in _tools)
        {
            t.BorderBrush = t == b ? Brushes.White : Brushes.Transparent;
        }
    }

    private void UsePen(Button b, Color color, double size, bool highlighter)
    {
        Select(b);
        _ink.EditingMode = InkCanvasEditingMode.Ink;
        _ink.DefaultDrawingAttributes = new DrawingAttributes
        {
            Color = highlighter ? Color.FromArgb(0x80, color.R, color.G, color.B) : color,
            Width = size,
            Height = highlighter ? size * 0.6 : size,
            IsHighlighter = highlighter,
            StylusTip = highlighter ? StylusTip.Rectangle : StylusTip.Ellipse,
            FitToCurve = true,
        };
    }
}
