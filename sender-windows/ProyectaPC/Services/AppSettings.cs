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
