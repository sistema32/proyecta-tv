using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// Changes a TV's settings from this computer, and saves or loads them as a proyecta.json file
/// to set up many rooms the same way (also from the command line, see TvConfig).
/// </summary>
public sealed class ConfigureTvWindow : DarkDialog
{
    private static readonly string[] QualityLabels = { "Texto nítido", "Video fluido", "Red lenta" };
    private static readonly string[] AudioLabels = { "En la TV", "En el computador" };
    private static readonly string[] ImageLabels = { "Ajustar (mantiene la forma)", "Llenar la pantalla" };
    private static readonly string[] TakeoverLabels = { "No permitir", "Preguntar en la TV", "Permitir siempre" };
    private static readonly string[] YesNo = { "Sí", "No" };

    private readonly TextBox _target;
    private readonly TextBox _name;
    private readonly ComboBox _quality = Choice(QualityLabels);
    private readonly ComboBox _audio = Choice(AudioLabels);
    private readonly ComboBox _image = Choice(ImageLabels);
    private readonly ComboBox _takeover = Choice(TakeoverLabels);
    private readonly ComboBox _autostart = Choice(YesNo);
    private readonly ComboBox _screensaver = Choice(YesNo);
    private readonly TextBox _schedule = Field("", 20);
    private readonly ComboBox _adminMode = Choice(new[] { "Configurar uno nuevo", "Quitarlo" });
    private readonly PasswordBox _newPin = PinField();
    private readonly PasswordBox _currentPin = PinField();
    private readonly TextBlock _result = new() { FontSize = 13, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 14, 0, 0) };
    private readonly Button _apply;

    public ConfigureTvWindow(Window owner, TvEntry? tv) : base(owner, "Configurar una TV", 520)
    {
        Body.Children.Add(Paragraph(
            "Cambia los ajustes de una TV desde este computador. Solo se envían los campos que cambies. " +
            "Si la TV tiene PIN de administrador, escríbelo abajo; si no, alguien debe aceptar el cambio en la TV."));

        Body.Children.Add(Label("TV (IP o código de sala)"));
        _target = Field(tv?.Address ?? "", 40);
        Body.Children.Add(_target);

        var grid = new Grid { Margin = new Thickness(0, 4, 0, 0) };
        grid.ColumnDefinitions.Add(new ColumnDefinition());
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(16) });
        grid.ColumnDefinitions.Add(new ColumnDefinition());
        var left = new StackPanel();
        var right = new StackPanel();
        Grid.SetColumn(right, 2);
        grid.Children.Add(left);
        grid.Children.Add(right);
        Body.Children.Add(grid);

        left.Children.Add(Label("Nombre de la TV (vacío: sin cambios)"));
        _name = Field();
        left.Children.Add(_name);
        left.Children.Add(Label("Calidad de imagen"));
        left.Children.Add(_quality);
        left.Children.Add(Label("Sonido"));
        left.Children.Add(_audio);
        left.Children.Add(Label("Imagen"));
        left.Children.Add(_image);
        left.Children.Add(Label("Otro computador quiere transmitir"));
        left.Children.Add(_takeover);

        right.Children.Add(Label("Abrir al encender la TV"));
        right.Children.Add(_autostart);
        right.Children.Add(Label("Protector de pantalla"));
        right.Children.Add(_screensaver);
        right.Children.Add(Label("Horario de uso (vacío: sin cambios; «siempre» lo quita)"));
        _schedule.ToolTip = "Por ejemplo 07:30-18:30 (lunes a viernes) o 08:00-13:00/6 (sábado)";
        right.Children.Add(_schedule);
        right.Children.Add(Label("PIN de administrador"));
        right.Children.Add(_adminMode);
        right.Children.Add(Label("Nuevo PIN (4 a 8 números)"));
        right.Children.Add(_newPin);
        right.Children.Add(Label("PIN actual de la TV, si tiene"));
        right.Children.Add(_currentPin);

        Body.Children.Add(_result);

        AddButton("Cargar archivo…", (_, _) => LoadFile());
        AddButton("Guardar archivo…", (_, _) => SaveFile());
        AddButton("Cerrar", (_, _) => Close());
        _apply = AddButton("Aplicar", async (_, _) => await ApplyAsync(), primary: true);
        Loaded += (_, _) => (_target.Text.Length == 0 ? (Control)_target : _name).Focus();
    }

    private TvConfig Read()
    {
        static string? Pick(ComboBox c, string[] values) => c.SelectedIndex > 0 ? values[c.SelectedIndex - 1] : null;
        static bool? PickBool(ComboBox c) => c.SelectedIndex switch { 1 => true, 2 => false, _ => null };
        var config = new TvConfig
        {
            Name = string.IsNullOrWhiteSpace(_name.Text) ? null : _name.Text.Trim(),
            Quality = Pick(_quality, TvConfig.Qualities),
            Audio = Pick(_audio, TvConfig.Audios),
            Image = Pick(_image, TvConfig.Images),
            Takeover = Pick(_takeover, TvConfig.Takeovers),
            Autostart = PickBool(_autostart),
            Screensaver = PickBool(_screensaver),
            Schedule = _schedule.Text.Trim() switch
            {
                "" => null,
                var t when t.Equals("siempre", StringComparison.OrdinalIgnoreCase) => "",
                var t => t.Contains('/') ? t : t + "/12345",
            },
            NewAdminPin = _adminMode.SelectedIndex switch { 1 => _newPin.Password, 2 => "", _ => null },
        };
        config.Validate();
        return config;
    }

    private void Show(TvConfig c)
    {
        static void Set(ComboBox box, string[] values, string? v) => box.SelectedIndex = v == null ? 0 : Array.IndexOf(values, v) + 1;
        _name.Text = c.Name ?? "";
        Set(_quality, TvConfig.Qualities, c.Quality);
        Set(_audio, TvConfig.Audios, c.Audio);
        Set(_image, TvConfig.Images, c.Image);
        Set(_takeover, TvConfig.Takeovers, c.Takeover);
        _autostart.SelectedIndex = c.Autostart switch { true => 1, false => 2, _ => 0 };
        _screensaver.SelectedIndex = c.Screensaver switch { true => 1, false => 2, _ => 0 };
        _schedule.Text = c.Schedule switch { null => "", "" => "siempre", var v => v };
        _adminMode.SelectedIndex = c.NewAdminPin switch { null => 0, "" => 2, _ => 1 };
        _newPin.Password = c.NewAdminPin ?? "";
    }

    private void SetResult(string text, bool ok)
    {
        _result.Text = text;
        _result.Foreground = ok ? OkBrush : ErrorBrush;
    }

    private async Task ApplyAsync()
    {
        TvConfig config;
        try
        {
            config = Read();
        }
        catch (FormatException ex)
        {
            SetResult(ex.Message, false);
            return;
        }
        var ip = TvConfig.ResolveTarget(_target.Text, out var error);
        if (ip == null)
        {
            SetResult(error!, false);
            return;
        }
        _apply.IsEnabled = false;
        SetResult(string.IsNullOrEmpty(_currentPin.Password)
            ? "Enviando… si la TV no tiene PIN de administrador, acepta el cambio en la TV."
            : "Enviando…", true);
        var (ok, message) = await TvConfig.ApplyAsync(ip, config, _currentPin.Password);
        SetResult(message, ok);
        _apply.IsEnabled = true;
    }

    private void LoadFile()
    {
        var dialog = new OpenFileDialog { Filter = "Configuración de Proyecta (*.json)|*.json" };
        if (dialog.ShowDialog(this) != true)
        {
            return;
        }
        try
        {
            Show(TvConfig.Load(dialog.FileName));
            SetResult("Archivo cargado. Revisa los valores y presiona Aplicar.", true);
        }
        catch (Exception ex) when (ex is IOException or FormatException or JsonException or InvalidOperationException)
        {
            SetResult("No se pudo leer el archivo: " + ex.Message, false);
        }
    }

    private void SaveFile()
    {
        TvConfig config;
        try
        {
            config = Read();
        }
        catch (FormatException ex)
        {
            SetResult(ex.Message, false);
            return;
        }
        var dialog = new SaveFileDialog { Filter = "Configuración de Proyecta (*.json)|*.json", FileName = "proyecta.json" };
        if (dialog.ShowDialog(this) == true)
        {
            config.Save(dialog.FileName);
            SetResult("Guardado. Para aplicarlo a muchas TVs: ProyectaPC.exe --configure-tv <ip|código> \"" +
                      Path.GetFileName(dialog.FileName) + "\" --name \"Sala 3\"", true);
        }
    }
}
