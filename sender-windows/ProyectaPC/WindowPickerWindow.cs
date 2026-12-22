using System.Windows;
using System.Windows.Controls;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>Chooses the one window the TV shows (with the TV as a second screen).</summary>
public sealed class WindowPickerWindow : DarkDialog
{
    private readonly StackPanel _list = new() { Margin = new Thickness(0, 10, 0, 0) };

    /// <summary>The chosen window, IntPtr.Zero for "the whole second screen", or null if cancelled.</summary>
    public IntPtr? Chosen { get; private set; }

    public WindowPickerWindow(Window owner, IntPtr current) : base(owner, "Mostrar solo una ventana en la TV", 520)
    {
        Body.Children.Add(Paragraph(
            "Mientras transmites, la ventana elegida pasa a la TV, que la muestra completa; tu correo, el " +
            "escritorio y las demás ventanas quedan solo en tu pantalla. Al terminar, la ventana vuelve a su lugar."));
        var scroll = new ScrollViewer { MaxHeight = 320, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = _list };
        Body.Children.Add(scroll);
        Add("Ninguna: la TV muestra la segunda pantalla completa", IntPtr.Zero, current == IntPtr.Zero);
        foreach (var w in WindowMover.List())
        {
            Add(w.Label, w.Handle, w.Handle == current);
        }
        AddButton("Cancelar", (_, _) => Close());
        AddButton("Aplicar", (_, _) =>
        {
            var chosen = _list.Children.OfType<RadioButton>().FirstOrDefault(r => r.IsChecked == true);
            Chosen = chosen == null ? null : (IntPtr)chosen.Tag;
            DialogResult = true;
        }, primary: true);
    }

    private void Add(string label, IntPtr handle, bool selected)
    {
        _list.Children.Add(new RadioButton
        {
            Content = label.Length > 90 ? label[..90] + "…" : label,
            Tag = handle,
            IsChecked = selected,
            GroupName = "window",
            Foreground = System.Windows.Media.Brushes.White,
            FontSize = 14,
            Margin = new Thickness(0, 5, 0, 0),
        });
    }
}
