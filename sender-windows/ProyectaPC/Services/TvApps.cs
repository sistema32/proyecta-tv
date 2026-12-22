using System.Diagnostics;
using System.IO;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text.Json;

namespace ProyectaPC.Services;

/// <summary>An app the TV may open on this computer: the name shown on the TV, and what it opens.</summary>
public sealed record TvApp(string Name, string Target);

/// <summary>
/// The apps someone at the TV may open on this computer while it is shown there ("Abrir una app
/// en el computador" in the TV's menu), for example GeoGebra or today's presentation.
///
/// The list is IT's: it lives in %ProgramData%\Proyecta\apps.json, which only administrators can
/// change. The TV only ever gets the names; what each one opens (a program, a document or a web
/// page) stays here, and it opens as the signed-in user, never as administrator. So the TV can
/// open nothing but what IT listed.
/// </summary>
public static class TvApps
{
    public const int MaxApps = 30;
    public const int MaxName = 60;

    public static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Proyecta", "apps.json");

    public static List<TvApp> Load() => Load(FilePath);

    internal static List<TvApp> Load(string path)
    {
        try
        {
            return File.Exists(path) ? Parse(File.ReadAllText(path)) : new List<TvApp>();
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            return new List<TvApp>();
        }
    }

    /// <summary>The valid entries of a list (bad ones are left out), at most <see cref="MaxApps"/>.</summary>
    internal static List<TvApp> Parse(string json)
    {
        var result = new List<TvApp>();
        try
        {
            var items = JsonSerializer.Deserialize<List<TvApp>>(json, new JsonSerializerOptions { PropertyNameCaseInsensitive = true });
            foreach (var app in items ?? new List<TvApp>())
            {
                if (Check(app) == null && result.All(a => !a.Name.Equals(app.Name.Trim(), StringComparison.OrdinalIgnoreCase)))
                {
                    result.Add(app with { Name = app.Name.Trim(), Target = app.Target.Trim() });
                }
                if (result.Count == MaxApps)
                {
                    break;
                }
            }
        }
        catch (JsonException)
        {
            // A broken file is an empty list
        }
        return result;
    }

    /// <summary>Why an entry is not valid, or null.</summary>
    public static string? Check(TvApp? app)
    {
        if (app == null || string.IsNullOrWhiteSpace(app.Name) || app.Name.Trim().Length > MaxName)
        {
            return $"El nombre debe tener entre 1 y {MaxName} caracteres.";
        }
        if (app.Name.Any(char.IsControl))
        {
            return "El nombre tiene caracteres no válidos.";
        }
        if (string.IsNullOrWhiteSpace(app.Target))
        {
            return "Falta qué abre: un programa, un documento o una página web.";
        }
        var target = app.Target.Trim();
        var isWeb = target.StartsWith("https://", StringComparison.OrdinalIgnoreCase)
                    || target.StartsWith("http://", StringComparison.OrdinalIgnoreCase);
        // A full Windows path (C:\… or \\server\…), checked the same way on any system
        var isPath = System.Text.RegularExpressions.Regex.IsMatch(target, @"^([A-Za-z]:\\|\\\\[^\\]+\\)");
        if (!isWeb && !isPath)
        {
            return "Debe ser una ruta completa (C:\\…) o una dirección web (https://…).";
        }
        return null;
    }

    /// <summary>
    /// Runs elevated ("--save-apps file"): copies a list into place, readable by every user but
    /// writable only by administrators. Returns a process exit code.
    /// </summary>
    public static int Save(string fromFile)
    {
        var apps = Parse(File.ReadAllText(fromFile));
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        File.WriteAllText(FilePath, JsonSerializer.Serialize(apps, new JsonSerializerOptions { WriteIndented = true }));
        var security = new FileSecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
            FileSystemRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null),
            FileSystemRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.BuiltinUsersSid, null),
            FileSystemRights.Read, AccessControlType.Allow));
        new FileInfo(FilePath).SetAccessControl(security);
        return 0;
    }

    /// <summary>Opens the app with this name as the signed-in user. False if it is not on the list or fails.</summary>
    public static bool Open(IEnumerable<TvApp> apps, string name)
    {
        var app = apps.FirstOrDefault(a => a.Name.Equals(name, StringComparison.OrdinalIgnoreCase));
        if (app == null)
        {
            return false;
        }
        try
        {
            using var _ = Process.Start(new ProcessStartInfo(app.Target) { UseShellExecute = true });
            return true;
        }
        catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or InvalidOperationException or FileNotFoundException)
        {
            return false;
        }
    }
}
