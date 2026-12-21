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

    /// <summary>True when the TV is to be a second screen (Chosen is the virtual monitor).</summary>
    public bool Extend { get; private set; }

    /// <summary>True when the person asked to install the second screen first.</summary>
    public bool InstallRequested { get; private set; }

    private const string ExtendTag = "extend:";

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
        var extending = SunshineManager.ConfiguredToExtend();
        AddOption("Automática (la pantalla principal)", "", string.IsNullOrEmpty(current) && !extending);
        foreach (var d in displays)
        {
            AddOption(d.Label, d.DeviceId, !extending && string.Equals(d.DeviceId, current, StringComparison.OrdinalIgnoreCase));
        }
        _status.Text = displays.Count switch
        {
            0 => "Sunshine no informó las pantallas. Puedes dejar la automática.",
            1 => "Este computador tiene una sola pantalla activa.",
            _ => $"{displays.Count} pantallas activas.",
        };

        // The TV as a second screen (extend): a virtual monitor that only exists while casting
        if (VirtualDisplay.IsInstalled())
        {
            string? id = null;
            try
            {
                id = await sunshine.GetVirtualDisplayIdAsync();
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
            }
            if (id != null)
            {
                AddOption("La TV como segunda pantalla (extender): arrastra ventanas a la TV; " +
                          "en PowerPoint, la presentación va a la TV y las notas quedan aquí",
                    ExtendTag + id, SunshineManager.ConfiguredToExtend());
            }
            else
            {
                Body.Children.Add(Paragraph("La segunda pantalla está instalada, pero Sunshine todavía no la ve. " +
                                            "Vuelve a abrir esta ventana en un momento.", 13));
            }
        }
        else if (VirtualDisplay.PackageInf() != null)
        {
            Body.Children.Add(Paragraph("¿Quieres usar la TV como segunda pantalla (extender en vez de duplicar)? " +
                                        "Hace falta instalar una pantalla virtual una vez (permiso de administrador; " +
                                        "Windows puede preguntar si confía en el software de «SignPath Foundation»).", 13));
            var install = new Button
            {
                Content = "Instalar segunda pantalla…",
                Margin = new Thickness(0, 8, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Left,
                Padding = new Thickness(14, 6, 14, 6),
            };
            install.Click += (_, _) =>
            {
                InstallRequested = true;
                DialogResult = false;
            };
            Body.Children.Add(install);
        }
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
        var tag = (string)chosen.Tag;
        Extend = tag.StartsWith(ExtendTag, StringComparison.Ordinal);
        Chosen = Extend ? tag[ExtendTag.Length..] : tag;
        DialogResult = true;
    }
}
