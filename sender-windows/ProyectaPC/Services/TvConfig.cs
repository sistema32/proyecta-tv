using System.IO;
using System.Net;
using System.Net.Http;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace ProyectaPC.Services;

/// <summary>
/// Settings for a Proyecta TV, sent with POST /api/v1/config and saved as proyecta.json files.
/// Every field is optional; only the ones present are changed on the TV.
/// </summary>
public sealed class TvConfig
{
    public string? Name { get; set; }
    /// <summary>sharp, smooth or slow_network</summary>
    public string? Quality { get; set; }
    /// <summary>tv or pc</summary>
    public string? Audio { get; set; }
    /// <summary>fit (keeps its shape) or fill (fills the TV)</summary>
    public string? Image { get; set; }
    /// <summary>never, ask or always</summary>
    public string? Takeover { get; set; }
    public bool? Autostart { get; set; }
    public bool? Screensaver { get; set; }
    /// <summary>Hours of use, "07:30-18:30/12345" (1 = Monday … 7 = Sunday); "" for always; null leaves it.</summary>
    public string? Schedule { get; set; }
    /// <summary>New administrator PIN (4–8 digits), "" to remove it, null to leave it as it is.</summary>
    public string? NewAdminPin { get; set; }

    public static readonly string[] Qualities = { "sharp", "smooth", "slow_network" };
    public static readonly string[] Audios = { "tv", "pc" };
    public static readonly string[] Images = { "fit", "fill" };
    public static readonly string[] Takeovers = { "never", "ask", "always" };

    public JsonObject ToJson()
    {
        var o = new JsonObject();
        if (!string.IsNullOrWhiteSpace(Name)) o["name"] = Name.Trim();
        if (Quality != null) o["quality"] = Quality;
        if (Audio != null) o["audio"] = Audio;
        if (Image != null) o["image"] = Image;
        if (Takeover != null) o["takeover"] = Takeover;
        if (Autostart != null) o["autostart"] = Autostart.Value;
        if (Screensaver != null) o["screensaver"] = Screensaver.Value;
        if (Schedule != null) o["schedule"] = Schedule;
        if (NewAdminPin != null) o["newAdminPin"] = NewAdminPin;
        return o;
    }

    public static TvConfig FromJson(JsonObject o)
    {
        string? Str(string key) => o.TryGetPropertyValue(key, out var v) && v != null ? v.GetValue<string>() : null;
        bool? Bool(string key) => o.TryGetPropertyValue(key, out var v) && v != null ? v.GetValue<bool>() : null;
        var c = new TvConfig
        {
            Name = Str("name"),
            Quality = Str("quality"),
            Audio = Str("audio"),
            Image = Str("image"),
            Takeover = Str("takeover"),
            Autostart = Bool("autostart"),
            Screensaver = Bool("screensaver"),
            Schedule = Str("schedule"),
            NewAdminPin = Str("newAdminPin"),
        };
        c.Validate();
        return c;
    }

    public void Validate()
    {
        if (Quality != null && !Qualities.Contains(Quality)) throw new FormatException("quality debe ser sharp, smooth o slow_network.");
        if (Audio != null && !Audios.Contains(Audio)) throw new FormatException("audio debe ser tv o pc.");
        if (!string.IsNullOrEmpty(Schedule) &&
            !System.Text.RegularExpressions.Regex.IsMatch(Schedule, @"^\d{1,2}:\d{2}-\d{1,2}:\d{2}(/[1-7]{1,7})?$"))
            throw new FormatException("schedule se escribe como 07:30-18:30/12345 (1 = lunes … 7 = domingo).");
        if (Image != null && !Images.Contains(Image)) throw new FormatException("image debe ser fit o fill.");
        if (Takeover != null && !Takeovers.Contains(Takeover)) throw new FormatException("takeover debe ser never, ask o always.");
        if (NewAdminPin is { Length: > 0 } pin && !(pin.Length is >= 4 and <= 8 && pin.All(char.IsAsciiDigit)))
            throw new FormatException("newAdminPin debe tener de 4 a 8 números.");
        if (Name is { Length: > 60 }) throw new FormatException("name puede tener hasta 60 caracteres.");
    }

    public static TvConfig Load(string path)
    {
        var node = JsonNode.Parse(File.ReadAllText(path)) as JsonObject
                   ?? throw new FormatException("El archivo no contiene un objeto JSON.");
        return FromJson(node);
    }

    public void Save(string path)
    {
        File.WriteAllText(path, ToJson().ToJsonString(new JsonSerializerOptions { WriteIndented = true }));
    }

    /// <summary>Turns "192.168.1.50" or a room code like "K7-4F" into an IP address.</summary>
    public static string? ResolveTarget(string text, out string? error)
    {
        error = null;
        text = text.Trim();
        if (IPAddress.TryParse(text, out _))
        {
            return text;
        }
        if (RoomCode.LooksLikeCode(text))
        {
            return RoomCode.ToIp(text, NetInfo.Current().Ip, out error);
        }
        error = "Escribe la IP de la TV (por ejemplo 192.168.1.50) o su código de sala (por ejemplo K7-4F).";
        return null;
    }

    /// <summary>Sends the settings. Returns (success, message for the user).</summary>
    public static async Task<(bool Ok, string Message)> ApplyAsync(string ip, TvConfig config, string? adminPin, CancellationToken ct = default)
    {
        var body = config.ToJson();
        if (body.Count == 0)
        {
            return (false, "No hay cambios que enviar.");
        }
        body["sender"] = Environment.MachineName;
        if (!string.IsNullOrEmpty(adminPin))
        {
            body["adminPin"] = adminPin;
        }
        try
        {
            var (status, resp) = await new ReceiverClient(ip).ConfigureAsync(body, ct);
            if (status == HttpStatusCode.OK)
            {
                return (true, $"Configuración aplicada en {resp["name"]?.GetValue<string>() ?? ip}.");
            }
            return (false, resp["message"]?.GetValue<string>() ?? $"La TV respondió con error {(int)status}.");
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            return (false, ReceiverClient.ExplainFailure(ex, "La TV", ip));
        }
    }

    /// <summary>--configure-tv &lt;ip|code&gt; &lt;file.json&gt; [--name "Sala 3"] [--admin-pin 1234]</summary>
    public static async Task<(int Code, string Message)> RunCommandLineAsync(string[] args)
    {
        const string usage = "Uso: ProyectaPC.exe --configure-tv <ip|código> <archivo.json> [--name \"Sala 3\"] [--admin-pin 1234]";
        if (args.Length < 2)
        {
            return (2, usage);
        }
        string? name = null, adminPin = null;
        for (var i = 2; i < args.Length; i++)
        {
            if (args[i] == "--name" && i + 1 < args.Length) name = args[++i];
            else if (args[i] == "--admin-pin" && i + 1 < args.Length) adminPin = args[++i];
            else return (2, usage);
        }
        var ip = ResolveTarget(args[0], out var error);
        if (ip == null)
        {
            return (2, error!);
        }
        TvConfig config;
        try
        {
            config = Load(args[1]);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or FormatException or JsonException or InvalidOperationException)
        {
            return (2, "No se pudo leer " + args[1] + ": " + ex.Message);
        }
        if (name != null)
        {
            config.Name = name;
        }
        var (ok, message) = await ApplyAsync(ip, config, adminPin);
        return (ok ? 0 : 3, message);
    }
}
