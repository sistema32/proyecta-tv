using System.Windows;
using ProyectaPC.Services;

namespace ProyectaPC;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        // Elevated one-time setup: "ProyectaPC.exe --setup <user> <password> <input-on|input-off>"
        if (e.Args.Length == 4 && e.Args[0] == "--setup")
        {
            var code = SunshineManager.ApplySetup(e.Args[1], e.Args[2], e.Args[3] == "input-on");
            Shutdown(code);
            return;
        }

        base.OnStartup(e);
        new MainWindow().Show();
    }
}
