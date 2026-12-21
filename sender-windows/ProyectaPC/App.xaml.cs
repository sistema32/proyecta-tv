using System.Runtime.InteropServices;
using System.Windows;
using ProyectaPC.Services;

namespace ProyectaPC;

public partial class App : Application
{
    [DllImport("kernel32.dll")]
    private static extern bool AttachConsole(int processId);

    protected override async void OnStartup(StartupEventArgs e)
    {
        var args = e.Args;

        // Elevated helpers, started by this same app through the administrator prompt
        if (args.Length is 4 or 5 && args[0] == "--setup")
        {
            Shutdown(SunshineManager.ApplySetup(args[1], args[2], args[3] == "input-on", args.Length == 5 ? args[4] : null));
            return;
        }
        // Run by Proyecta's installer and uninstaller, which are already elevated
        // The installer passes the SID of the Windows user who ran it, who may use Proyecta's
        // Sunshine account afterwards
        if (args.Length is 1 or 2 && args[0] == "--installer-setup")
        {
            Shutdown(SunshineManager.InstallerSetup(args.Length == 2 ? args[1] : null));
            return;
        }
        // Run by the installer on every install or update (closes the access 0.6 and 0.7 left
        // open), and by IT: ProyectaPC.exe --allow-user "SALA3\\profesor" (as administrator)
        if (args.Length is 1 or 2 && args[0] is "--allow-user" or "--installer-secure")
        {
            AttachConsole(-1);
            var ok = MachineCredentials.Allow(args.Length == 2 ? args[1] : null);
            if (args[0] == "--allow-user")
            {
                Console.WriteLine();
                Console.WriteLine(ok ? "Listo: ese usuario puede usar Proyecta en este PC."
                    : "No se pudo: falta configurar Proyecta, el usuario no existe o falta ejecutar como administrador.");
            }
            Shutdown(ok || args[0] == "--installer-secure" ? 0 : 1);
            return;
        }
        if (args.Length >= 1 && args[0] == "--installer-uninstall")
        {
            Shutdown(SunshineManager.UninstallCleanup(args.Length == 2 && args[1] == "remove-sunshine"));
            return;
        }
        // For IT and CI: exit code 0 when Sunshine is installed, running and usable by Proyecta
        if (args.Length == 1 && args[0] == "--sunshine-status")
        {
            AttachConsole(-1);
            var status = await new SunshineManager(AppSettings.Load()).GetStatusAsync();
            Console.WriteLine();
            Console.WriteLine("Sunshine: " + status);
            Shutdown(status == SunshineStatus.Ready ? 0 : 1);
            return;
        }
        if (args.Length == 2 && args[0] == "--set-display")
        {
            Shutdown(SunshineManager.SetDisplay(args[1] == "auto" ? "" : args[1]));
            return;
        }
        if (args.Length == 2 && args[0] == "--set-private" && int.TryParse(args[1], out var index))
        {
            Shutdown(SunshineManager.SetNetworkPrivate(index));
            return;
        }

        // Command line for IT: ProyectaPC.exe --configure-tv <ip|code> <file.json> [--name "Sala 3"] [--admin-pin 1234]
        if (args.Length >= 1 && args[0] == "--configure-tv")
        {
            AttachConsole(-1); // print to the console that started us, if any
            var (code, message) = await TvConfig.RunCommandLineAsync(args.Skip(1).ToArray());
            Console.WriteLine();
            Console.WriteLine(message);
            Shutdown(code);
            return;
        }

        base.OnStartup(e);
        new MainWindow().Show();
    }
}
