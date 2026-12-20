using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>Chooses which screen of this computer is shown on the TV, when it has more than one.</summary>
public sealed class DisplayPickerWindow : DarkDialog
{
    private readonly StackPanel _list = new() { Margin = new Thickness(0, 12, 0, 0) };
    private readonly TextBlock _status;
    private readonly Button _ok;

    /// <summary>The chosen device id, "" for Sunshine's default, or null if cancelled.</summary>
    public string? Chosen { get; private set; }

    public DisplayPickerWindow(Window owner, SunshineManager sunshine) : base(owner, "Elegir la pantalla que se muestra", 480)
    {
        Body.Children.Add(Paragraph("Si este computador tiene más de una pantalla, elige cuál se ve en la TV. " +
                                    "El cambio reinicia Sunshine y vale desde la próxima transmisión."));
        _status = Paragraph("Buscando pantallas…", 14);
        Body.Children.Add(_status);
        Body.Children.Add(_list);

        AddButton("Cancelar", (_, _) => Close());
        _ok = AddButton("Aplicar", (_, _) => Accept(), primary: true);
        _ok.IsEnabled = false;

        Loaded += async (_, _) => await LoadAsync(sunshine);
    }

    private async Task LoadAsync(SunshineManager sunshine)
    {
        List<DisplayInfo> displays;
        try
        {
            displays = await sunshine.GetDisplaysAsync();
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            _status.Text = "No se pudo consultar a Sunshine. Revisa que esté listo.";
            return;
        }
        var current = SunshineManager.ConfiguredDisplay();
        AddOption("Automática (la pantalla principal)", "", string.IsNullOrEmpty(current));
        foreach (var d in displays)
        {
            AddOption(d.Label, d.DeviceId, string.Equals(d.DeviceId, current, StringComparison.OrdinalIgnoreCase));
        }
        _status.Text = displays.Count switch
        {
            0 => "Sunshine no informó las pantallas. Puedes dejar la automática.",
            1 => "Este computador tiene una sola pantalla activa.",
            _ => $"{displays.Count} pantallas activas.",
        };
        _ok.IsEnabled = true;
    }

    private void AddOption(string label, string id, bool selected)
    {
        _list.Children.Add(new RadioButton
        {
            Content = label,
            Tag = id,
            IsChecked = selected,
            GroupName = "display",
            Foreground = System.Windows.Media.Brushes.White,
            FontSize = 14,
            Margin = new Thickness(0, 6, 0, 0),
        });
    }

    private void Accept()
    {
        var chosen = _list.Children.OfType<RadioButton>().FirstOrDefault(r => r.IsChecked == true);
        if (chosen == null)
        {
            return;
        }
        Chosen = (string)chosen.Tag;
        DialogResult = true;
    }
}
