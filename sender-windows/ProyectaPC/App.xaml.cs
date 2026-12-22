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
        if (args.Length is 1 or 2 && args[0] == "--installer-motor")
        {
            Shutdown(SunshineManager.InstallMotor(args.Length == 2 ? args[1] : null));
            return;
        }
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
        if (args.Length is 2 or 3 && args[0] == "--set-display")
        {
            Shutdown(SunshineManager.SetDisplay(args[1] == "auto" ? "" : args[1], args.Length == 3 && args[2] == "extend"));
            return;
        }
        // The apps the TV may open here: only an administrator changes the list
        if (args.Length == 2 && args[0] == "--save-apps")
        {
            Shutdown(TvApps.Save(args[1]));
            return;
        }
        // The TV as a second screen: install or remove the virtual monitor (elevated)
        if (args.Length == 1 && args[0] == "--install-vdd")
        {
            int code;
            try
            {
                code = VirtualDisplay.Install();
                // Sunshine lists the screens when it starts
                SunshineManager.RestartService();
            }
            catch (System.ComponentModel.Win32Exception ex)
            {
                Console.Error.WriteLine("VDD install: " + ex.Message);
                code = 3;
            }
            Shutdown(code);
            return;
        }
        if (args.Length == 1 && args[0] == "--uninstall-vdd")
        {
            if (SunshineManager.ConfiguredToExtend())
            {
                SunshineManager.SetDisplay("", extend: false);
            }
            Shutdown(VirtualDisplay.Uninstall(evenIfNotOurs: true));
            return;
        }
        // For CI: two TVs with different content. Starts the second Sunshine on the virtual
        // monitor, checks its port, then stops it. Exit 0 when all of that worked.
        if (args.Length == 1 && args[0] == "--second-screen-check")
        {
            AttachConsole(-1);
            var settings = AppSettings.Load();
            var second = new SecondScreen(settings);
            string? id = null;
            try
            {
                id = await new SunshineManager(settings).GetVirtualDisplayIdAsync();
            }
            catch (Exception ex) when (ex is System.Net.Http.HttpRequestException or TaskCanceledException)
            {
            }
            var problem = await second.StartAsync(SunshineManager.ConfiguredToExtend(), id);
            var on = VirtualDisplay.ActiveMonitors().VirtualActive;
            second.Stop();
            var off = !VirtualDisplay.ActiveMonitors().VirtualActive;
            Console.WriteLine();
            Console.WriteLine($"second screen: {problem ?? "answered on " + SecondScreen.Port} virtualOn={on} offAfter={off}");
            Shutdown(problem == null && on && off ? 0 : 1);
            return;
        }
        // For IT and CI: is the virtual monitor installed, part of the desktop, seen by Sunshine?
        // Exit code: 1 installed + 2 on the desktop + 4 Sunshine lists it (8 if the query failed)
        if (args.Length == 1 && args[0] is "--vdd-status" or "--vdd-off")
        {
            AttachConsole(-1);
            if (args[0] == "--vdd-off")
            {
                VirtualDisplay.SwitchOff();
            }
            var installed = VirtualDisplay.IsInstalled();
            var (active, virtualOn) = VirtualDisplay.ActiveMonitors();
            string? id = null;
            var code = (installed ? 1 : 0) | (virtualOn ? 2 : 0);
            try
            {
                id = await new SunshineManager(AppSettings.Load()).GetVirtualDisplayIdAsync();
            }
            catch (Exception ex) when (ex is System.Net.Http.HttpRequestException or TaskCanceledException)
            {
                code |= 8;
            }
            if (id != null)
            {
                code |= 4;
            }
            Console.WriteLine();
            Console.WriteLine($"installed={installed} monitors={active} virtualOn={virtualOn} sunshineId={id ?? "-"}");
            Shutdown(code);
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
