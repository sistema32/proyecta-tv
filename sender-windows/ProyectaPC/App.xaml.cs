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
        if (args.Length == 4 && args[0] == "--setup")
        {
            Shutdown(SunshineManager.ApplySetup(args[1], args[2], args[3] == "input-on"));
            return;
        }
        // Run by Proyecta's installer and uninstaller, which are already elevated
        if (args.Length == 1 && args[0] == "--installer-setup")
        {
            Shutdown(SunshineManager.InstallerSetup());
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
