using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>
/// IT's list of apps the TV may open on this computer (TV menu: "Abrir una app en el computador").
/// Saving asks for administrator rights: teachers and students cannot add to it.
/// </summary>
public sealed class TvAppsWindow : DarkDialog
{
    private readonly List<TvApp> _apps = TvApps.Load();
    private readonly StackPanel _list = new() { Margin = new Thickness(0, 10, 0, 0) };
    private readonly TextBox _name = Field("", TvApps.MaxName);
    private readonly TextBox _target = Field("", 400);
    private readonly TextBlock _error = Paragraph("", 6);

    public TvAppsWindow(Window owner) : base(owner, "Apps que se pueden abrir desde la TV", 560)
    {
        Body.Children.Add(Paragraph(
            "Mientras este computador se ve en una TV, quien tenga el control remoto puede abrir aquí una de " +
            "estas apps desde el menú de la TV (OK → «Abrir una app en el computador»). La TV solo recibe los " +
            "nombres; se abre como el usuario de Windows, nunca como administrador. Guardar la lista pide " +
            "permiso de administrador, así que solo TI la cambia. Con el modo profesor activo, la TV no abre apps."));
        Body.Children.Add(_list);

        Body.Children.Add(Label("Nombre que se ve en la TV"));
        Body.Children.Add(_name);
        Body.Children.Add(Label("Qué abre: un programa, un documento o una página web (https://…)"));
        var row = new DockPanel();
        var browse = new Button { Content = "Buscar…", Margin = new Thickness(8, 0, 0, 0), Padding = new Thickness(12, 4, 12, 4) };
        browse.Click += (_, _) => Browse();
        DockPanel.SetDock(browse, Dock.Right);
        row.Children.Add(browse);
        row.Children.Add(_target);
        Body.Children.Add(row);
        var add = new Button
        {
            Content = "Agregar a la lista",
            Margin = new Thickness(0, 8, 0, 0),
            Padding = new Thickness(12, 4, 12, 4),
            HorizontalAlignment = HorizontalAlignment.Left,
        };
        add.Click += (_, _) => Add();
        Body.Children.Add(add);
        _error.Foreground = ErrorBrush;
        Body.Children.Add(_error);

        AddButton("Cancelar", (_, _) => Close());
        AddButton("Guardar (administrador)", async (_, _) => await SaveAsync(), primary: true);
        Render();
    }

    private void Render()
    {
        _list.Children.Clear();
        if (_apps.Count == 0)
        {
            _list.Children.Add(Paragraph("La lista está vacía: la TV no ofrece abrir apps.", 0));
        }
        foreach (var app in _apps.ToList())
        {
            var row = new DockPanel { Margin = new Thickness(0, 4, 0, 0) };
            var remove = new Button { Content = "Quitar", Padding = new Thickness(10, 2, 10, 2) };
            remove.Click += (_, _) =>
            {
                _apps.Remove(app);
                Render();
            };
            DockPanel.SetDock(remove, Dock.Right);
            row.Children.Add(remove);
            row.Children.Add(Paragraph($"{app.Name}  —  {app.Target}", 0));
            _list.Children.Add(row);
        }
    }

    private void Browse()
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Elegir un programa o documento",
            Filter = "Programas y documentos|*.exe;*.lnk;*.pptx;*.ppsx;*.pdf;*.docx;*.xlsx;*.html|Todos|*.*",
        };
        if (dialog.ShowDialog(this) == true)
        {
            _target.Text = dialog.FileName;
            if (_name.Text.Length == 0)
            {
                _name.Text = Path.GetFileNameWithoutExtension(dialog.FileName);
            }
        }
    }

    private void Add()
    {
        var app = new TvApp(_name.Text.Trim(), _target.Text.Trim());
        var error = TvApps.Check(app);
        if (error == null && _apps.Any(a => a.Name.Equals(app.Name, StringComparison.OrdinalIgnoreCase)))
        {
            error = "Ya hay una app con ese nombre.";
        }
        if (error == null && _apps.Count >= TvApps.MaxApps)
        {
            error = $"Caben {TvApps.MaxApps} apps como máximo.";
        }
        _error.Text = error ?? "";
        if (error != null)
        {
            return;
        }
        _apps.Add(app);
        _name.Text = "";
        _target.Text = "";
        Render();
    }

    private async Task SaveAsync()
    {
        var temp = Path.Combine(Path.GetTempPath(), $"proyecta-apps-{Guid.NewGuid():N}.json");
        await File.WriteAllTextAsync(temp, JsonSerializer.Serialize(_apps));
        try
        {
            var code = await SunshineManager.RunElevatedAsync("--save-apps", temp);
            if (code != 0)
            {
                _error.Text = code == -1
                    ? "Hace falta el permiso de administrador para cambiar la lista."
                    : "No se pudo guardar la lista.";
                return;
            }
        }
        finally
        {
            File.Delete(temp);
        }
        DialogResult = true;
    }
}
