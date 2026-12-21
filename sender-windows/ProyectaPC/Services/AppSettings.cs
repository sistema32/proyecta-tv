using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace ProyectaPC.Services;

/// <summary>
/// Per-user settings stored in %APPDATA%\Proyecta\settings.json.
/// The Sunshine password is encrypted with Windows DPAPI for the current user.
/// </summary>
public sealed class AppSettings
{
    public string? SunshineUser { get; set; }
    public string? SunshinePasswordProtected { get; set; }
    public bool AllowRemoteInput { get; set; }
    /// <summary>Old list of TVs added by IP; moved into KnownTvs on load.</summary>
    public List<string> ManualTvs { get; set; } = new();
    public List<KnownTv> KnownTvs { get; set; } = new();
    /// <summary>Where to look for new versions; null uses the project's GitHub releases.</summary>
    public string? UpdateUrl { get; set; }
    public DateTime? LastUpdateCheck { get; set; }

    private static string Dir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Proyecta");
    private static string FilePath => Path.Combine(Dir, "settings.json");

    private static readonly JsonSerializerOptions Json = new() { WriteIndented = true };

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(FilePath)) ?? new AppSettings();
            }
        }
        catch (Exception)
        {
            // A corrupt settings file should not stop the app; start fresh.
        }
        return new AppSettings();
    }

    public void Save()
    {
        Directory.CreateDirectory(Dir);
        File.WriteAllText(FilePath, JsonSerializer.Serialize(this, Json));
    }

    public string? GetSunshinePassword()
    {
        if (string.IsNullOrEmpty(SunshinePasswordProtected))
        {
            return null;
        }
        try
        {
            var bytes = ProtectedData.Unprotect(Convert.FromBase64String(SunshinePasswordProtected), null,
                DataProtectionScope.CurrentUser);
            return Encoding.UTF8.GetString(bytes);
        }
        catch (CryptographicException)
        {
            return null;
        }
    }

    public void SetSunshinePassword(string password)
    {
        var bytes = ProtectedData.Protect(Encoding.UTF8.GetBytes(password), null, DataProtectionScope.CurrentUser);
        SunshinePasswordProtected = Convert.ToBase64String(bytes);
    }
}

/// <summary>
/// The Sunshine account for every Windows user of this PC, in %ProgramData%\Proyecta\sunshine.json.
/// Written by the elevated setup (the installer or the Configurar button), so a teacher who signs in
/// with another account can cast without setting Sunshine up again. The password is encrypted with
/// DPAPI for this machine: any local user can read it, which only lets them approve TV PINs through
/// Sunshine's API, and that API only answers on this PC.
/// </summary>
public static class MachineCredentials
{
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("Proyecta PC / Sunshine");

    public static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Proyecta", "sunshine.json");

    private sealed class Stored
    {
        public string User { get; set; } = "";
        public string PasswordProtected { get; set; } = "";
    }

    /// <summary>Runs elevated.</summary>
    public static void Save(string user, string password)
    {
        var bytes = ProtectedData.Protect(Encoding.UTF8.GetBytes(password), Entropy, DataProtectionScope.LocalMachine);
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        File.WriteAllText(FilePath, JsonSerializer.Serialize(new Stored
        {
            User = user,
            PasswordProtected = Convert.ToBase64String(bytes),
        }));
    }

    public static (string User, string Password)? Load()
    {
        try
        {
            if (!File.Exists(FilePath))
            {
                return null;
            }
            var stored = JsonSerializer.Deserialize<Stored>(File.ReadAllText(FilePath));
            if (stored == null || stored.User.Length == 0 || stored.PasswordProtected.Length == 0)
            {
                return null;
            }
            var bytes = ProtectedData.Unprotect(Convert.FromBase64String(stored.PasswordProtected), Entropy,
                DataProtectionScope.LocalMachine);
            return (stored.User, Encoding.UTF8.GetString(bytes));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException
                                       or FormatException or CryptographicException)
        {
            return null;
        }
    }

    /// <summary>Runs elevated, when Proyecta is uninstalled.</summary>
    public static void Delete()
    {
        try
        {
            File.Delete(FilePath);
            var dir = Path.GetDirectoryName(FilePath)!;
            if (Directory.Exists(dir) && !Directory.EnumerateFileSystemEntries(dir).Any())
            {
                Directory.Delete(dir);
            }
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            // Nothing secret is lost by leaving it: Sunshine is gone too
        }
    }
}
