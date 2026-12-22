using System.IO;
using System.Security.AccessControl;
using System.Security.Principal;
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
    /// <summary>The account of this user's second Sunshine (another TV with other content), DPAPI.</summary>
    public string? SecondPasswordProtected { get; set; }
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

    public string? GetSecondPassword() => Unprotect(SecondPasswordProtected);

    public void SetSecondPassword(string password) =>
        SecondPasswordProtected = Convert.ToBase64String(
            ProtectedData.Protect(Encoding.UTF8.GetBytes(password), null, DataProtectionScope.CurrentUser));

    private static string? Unprotect(string? value)
    {
        if (string.IsNullOrEmpty(value))
        {
            return null;
        }
        try
        {
            return Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(value), null,
                DataProtectionScope.CurrentUser));
        }
        catch (Exception ex) when (ex is CryptographicException or FormatException)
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
/// The Sunshine account Proyecta uses, in %ProgramData%\Proyecta\sunshine.json, written by the
/// elevated setup (the installer or the Configurar button).
///
/// Only SYSTEM, administrators (elevated) and the Windows users an administrator allowed can read
/// it: whoever installed Proyecta, whoever pressed Configurar with an administrator's consent, and
/// anyone added with "ProyectaPC.exe --allow-user". It must not be readable by every user: with
/// it, Sunshine's API can set commands that Sunshine runs as administrator, so a student's limited
/// account could take over the PC. (0.6 and 0.7 left it readable by all users; the installer and
/// Configurar now close that.)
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

    /// <summary>Runs elevated. Keeps the users already allowed and adds <paramref name="allow"/>.</summary>
    public static void Save(string user, string password, string? allow)
    {
        var bytes = ProtectedData.Protect(Encoding.UTF8.GetBytes(password), Entropy, DataProtectionScope.LocalMachine);
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        var readers = Readers();
        File.WriteAllText(FilePath, JsonSerializer.Serialize(new Stored
        {
            User = user,
            PasswordProtected = Convert.ToBase64String(bytes),
        }));
        if (allow != null)
        {
            readers.Add(ToSid(allow));
        }
        Restrict(readers);
    }

    /// <summary>
    /// Runs elevated: lets this Windows user (or group), as "DOMAIN\name" or a SID, use the
    /// account too, and takes away read access from everyone else. Returns false if there is no
    /// account yet or the name is unknown.
    /// </summary>
    public static bool Allow(string? who)
    {
        if (!File.Exists(FilePath))
        {
            return false;
        }
        var readers = Readers();
        if (!string.IsNullOrWhiteSpace(who))
        {
            try
            {
                readers.Add(ToSid(who));
            }
            catch (Exception ex) when (ex is IdentityNotMappedException or ArgumentException or SystemException)
            {
                Restrict(readers);
                return false;
            }
        }
        Restrict(readers);
        return true;
    }

    private static SecurityIdentifier ToSid(string who) =>
        who.StartsWith("S-1-", StringComparison.OrdinalIgnoreCase)
            ? new SecurityIdentifier(who)
            : (SecurityIdentifier)new NTAccount(who).Translate(typeof(SecurityIdentifier));

    private static readonly SecurityIdentifier System = new(WellKnownSidType.LocalSystemSid, null);
    private static readonly SecurityIdentifier Admins = new(WellKnownSidType.BuiltinAdministratorsSid, null);

    /// <summary>
    /// The individual users allowed now: never broad groups that 0.6 and 0.7 let in (Users,
    /// Authenticated Users, Everyone), which are dropped here.
    /// </summary>
    private static HashSet<SecurityIdentifier> Readers()
    {
        var readers = new HashSet<SecurityIdentifier>();
        if (!File.Exists(FilePath))
        {
            return readers;
        }
        var broad = new[]
        {
            new SecurityIdentifier(WellKnownSidType.BuiltinUsersSid, null),
            new SecurityIdentifier(WellKnownSidType.AuthenticatedUserSid, null),
            new SecurityIdentifier(WellKnownSidType.WorldSid, null),
            new SecurityIdentifier(WellKnownSidType.InteractiveSid, null),
            new SecurityIdentifier(WellKnownSidType.CreatorOwnerSid, null),
            System,
            Admins,
        };
        var rules = new FileInfo(FilePath).GetAccessControl()
            .GetAccessRules(includeExplicit: true, includeInherited: false, typeof(SecurityIdentifier));
        foreach (FileSystemAccessRule rule in rules)
        {
            if (rule.AccessControlType == AccessControlType.Allow && rule.IdentityReference is SecurityIdentifier sid
                && !broad.Contains(sid))
            {
                readers.Add(sid);
            }
        }
        return readers;
    }

    private static void Restrict(IEnumerable<SecurityIdentifier> readers)
    {
        var security = new FileSecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        security.AddAccessRule(new FileSystemAccessRule(System, FileSystemRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new FileSystemAccessRule(Admins, FileSystemRights.FullControl, AccessControlType.Allow));
        foreach (var sid in readers)
        {
            security.AddAccessRule(new FileSystemAccessRule(sid, FileSystemRights.Read, AccessControlType.Allow));
        }
        new FileInfo(FilePath).SetAccessControl(security);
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
