using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace ProyectaPC;

/// <summary>Base for the app's dialogs built in code: same dark, rounded look as InputDialog.</summary>
public class DarkDialog : Window
{
    protected readonly StackPanel Body = new();
    protected readonly StackPanel Buttons = new()
    {
        Orientation = Orientation.Horizontal,
        HorizontalAlignment = HorizontalAlignment.Right,
        Margin = new Thickness(0, 22, 0, 0),
    };

    public static readonly Brush FieldBg = new SolidColorBrush(Color.FromRgb(0x0E, 0x12, 0x17));
    public static readonly Brush Soft = new SolidColorBrush(Color.FromRgb(0xC9, 0xD1, 0xD9));
    public static readonly Brush ErrorBrush = new SolidColorBrush(Color.FromRgb(0xFF, 0x8A, 0x80));
    public static readonly Brush OkBrush = new SolidColorBrush(Color.FromRgb(0x3D, 0xDC, 0x84));

    protected DarkDialog(Window? owner, string title, double width)
    {
        Owner = owner;
        Width = width;
        SizeToContent = SizeToContent.Height;
        WindowStartupLocation = owner != null ? WindowStartupLocation.CenterOwner : WindowStartupLocation.CenterScreen;
        ResizeMode = ResizeMode.NoResize;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ShowInTaskbar = false;
        FontFamily = new FontFamily("Segoe UI");
        Foreground = Brushes.White;
        Title = title;

        var root = new StackPanel();
        var header = new TextBlock { Text = title, FontSize = 20, FontWeight = FontWeights.Bold, TextWrapping = TextWrapping.Wrap };
        root.Children.Add(header);
        root.Children.Add(Body);
        root.Children.Add(Buttons);
        Content = new Border
        {
            Background = new SolidColorBrush(Color.FromRgb(0x1B, 0x23, 0x2C)),
            CornerRadius = new CornerRadius(16),
            BorderBrush = new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40)),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(28),
            Child = root,
        };
        // The window has no title bar: drag it from anywhere
        MouseLeftButtonDown += (_, e) =>
        {
            if (e.ButtonState == MouseButtonState.Pressed)
            {
                try { DragMove(); } catch (InvalidOperationException) { }
            }
        };
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape)
            {
                Close();
            }
        };
    }

    protected Button AddButton(string text, RoutedEventHandler click, bool primary = false)
    {
        var b = new Button
        {
            Style = (Style)Application.Current.FindResource("PillButton"),
            Content = text,
            Margin = new Thickness(10, 0, 0, 0),
        };
        if (!primary)
        {
            b.Background = new SolidColorBrush(Color.FromRgb(0x2A, 0x34, 0x40));
        }
        b.Click += click;
        Buttons.Children.Add(b);
        return b;
    }

    protected static TextBlock Label(string text, double top = 14) => new()
    {
        Text = text,
        FontSize = 13,
        Foreground = Soft,
        Margin = new Thickness(0, top, 0, 4),
        TextWrapping = TextWrapping.Wrap,
    };

    protected static TextBlock Paragraph(string text, double top = 10) => new()
    {
        Text = text,
        FontSize = 14,
        Foreground = Soft,
        Margin = new Thickness(0, top, 0, 0),
        TextWrapping = TextWrapping.Wrap,
    };

    protected static TextBox Field(string text = "", int maxLength = 60) => new()
    {
        Text = text,
        MaxLength = maxLength,
        FontSize = 15,
        Padding = new Thickness(8, 5, 8, 5),
        Background = FieldBg,
        Foreground = Brushes.White,
        BorderBrush = new SolidColorBrush(Color.FromRgb(0x2E, 0x7D, 0xF6)),
        BorderThickness = new Thickness(1),
        CaretBrush = Brushes.White,
    };

    protected static PasswordBox PinField() => new()
    {
        MaxLength = 8,
        FontSize = 15,
        Padding = new Thickness(8, 5, 8, 5),
        Background = FieldBg,
        Foreground = Brushes.White,
        BorderBrush = new SolidColorBrush(Color.FromRgb(0x2E, 0x7D, 0xF6)),
        BorderThickness = new Thickness(1),
        CaretBrush = Brushes.White,
    };

    /// <summary>A choice list; the first item means "leave as it is" when <paramref name="keepLabel"/> is given.</summary>
    protected static ComboBox Choice(IEnumerable<string> items, string? keepLabel = "Sin cambios")
    {
        var c = new ComboBox { FontSize = 14, Padding = new Thickness(6, 4, 6, 4) };
        if (keepLabel != null)
        {
            c.Items.Add(keepLabel);
        }
        foreach (var i in items)
        {
            c.Items.Add(i);
        }
        c.SelectedIndex = 0;
        return c;
    }
}
