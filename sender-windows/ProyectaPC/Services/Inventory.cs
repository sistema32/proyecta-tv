using System.Text;

namespace ProyectaPC.Services;

/// <summary>One TV of the school as IT sees it: where it is, its version, state and use.</summary>
public sealed record InventoryRow(string Name, string Address, string Version, string State, string Schedule,
    int Casts, int Minutes, int Shows, DateTime? LastUsed, bool Online, int Decoders = -1)
{
    /// <summary>Older than this computer's Proyecta (versions are released together).</summary>
    public bool IsOutdated(Version current) =>
        System.Version.TryParse(Version, out var v) && v < new Version(current.Major, current.Minor, Math.Max(0, current.Build));
}

public static class Inventory
{
    public static string StateLabel(string? state, bool online) => !online ? "Sin respuesta" : state switch
    {
        "idle" => "Libre",
        "streaming" => "Mostrando un PC",
        "connecting" or "pairing" => "Conectando",
        "waiting_approval" => "Esperando aprobación",
        null or "" => "?",
        _ => state,
    };

    /// <summary>Split screen (two computers at once) needs two hardware decoders; -1 = unknown.</summary>
    public static string SplitLabel(int decoders) => decoders switch
    {
        < 0 => "?",
        >= 2 => "Posible",
        _ => "No",
    };

    public static string ScheduleLabel(string? schedule)
    {
        if (string.IsNullOrEmpty(schedule))
        {
            return "Siempre";
        }
        var parts = schedule.Split('/');
        var days = parts.Length > 1 ? parts[1] : "12345";
        var dayText = days switch
        {
            "12345" => "L-V",
            "1234567" => "todos los días",
            _ => string.Concat(days.Select(d => "LMMJVSD"[d - '1'])),
        };
        return parts[0] + " " + dayText;
    }

    /// <summary>A spreadsheet-friendly copy (semicolons, as Excel in Spanish expects).</summary>
    public static string ToCsv(IEnumerable<InventoryRow> rows)
    {
        static string Q(string s) => s.Contains(';') || s.Contains('"') || s.Contains('\n') ? "\"" + s.Replace("\"", "\"\"") + "\"" : s;
        var sb = new StringBuilder("TV;IP;Versión;Estado;Horario;Transmisiones (7 días);Minutos (7 días);Presentaciones (7 días);Último uso desde este PC;Pantalla dividida\r\n");
        foreach (var r in rows)
        {
            sb.Append(string.Join(";", Q(r.Name), Q(r.Address), Q(r.Version), Q(r.State), Q(r.Schedule),
                r.Casts, r.Minutes, r.Shows, r.LastUsed?.ToString("yyyy-MM-dd HH:mm") ?? "", SplitLabel(r.Decoders))).Append("\r\n");
        }
        return sb.ToString();
    }
}
