namespace ProyectaPC.Services;

/// <summary>A TV in the list. Paired, LastUsed and Online come from the known TVs (see TvMemory).</summary>
public sealed record TvEntry(string Name, string Address, int Port, string? Id, bool Manual,
    bool Paired = false, DateTime? LastUsed = null, bool Online = true);

/// <summary>A TV this computer has used or added, remembered by its receiver id so a new IP does not lose it.</summary>
public sealed class KnownTv
{
    /// <summary>The TV's receiver id ("" until the TV has answered once, for TVs added by IP).</summary>
    public string Id { get; set; } = "";
    public string Name { get; set; } = "";
    public string Address { get; set; } = "";
    public int Port { get; set; } = ReceiverClient.DefaultPort;
    /// <summary>Added by hand (room code or IP): always listed, even when not announced on the network.</summary>
    public bool Manual { get; set; }
    /// <summary>Paired with this computer's Sunshine: casting no longer asks for a PIN.</summary>
    public bool Paired { get; set; }
    /// <summary>The name this TV was paired under in Sunshine, used to unpair it.</summary>
    public string? SunshineName { get; set; }
    public DateTime? LastUsed { get; set; }
    /// <summary>Given by the TV the first time it accepted files from this computer; then it does not ask again.</summary>
    public string? FileToken { get; set; }
}

/// <summary>
/// Keeps the list of known TVs up to date: follows a TV to its new address by its id, records casts
/// and pairings, and orders the list so the last TV used comes first.
/// </summary>
public static class TvMemory
{
    /// <summary>Moves the old list of manual IPs (settings before 0.3) into the known TVs.</summary>
    public static void Migrate(AppSettings settings)
    {
        foreach (var ip in settings.ManualTvs)
        {
            if (!settings.KnownTvs.Any(k => k.Address == ip))
            {
                settings.KnownTvs.Add(new KnownTv { Address = ip, Name = ip, Manual = true });
            }
        }
        settings.ManualTvs.Clear();
    }

    /// <summary>The known entry for a TV: by id when there is one, else by address.</summary>
    public static KnownTv? Find(List<KnownTv> known, string? id, string address) =>
        (!string.IsNullOrEmpty(id) ? known.FirstOrDefault(k => k.Id == id) : null)
        ?? known.FirstOrDefault(k => k.Address == address && (string.IsNullOrEmpty(k.Id) || string.IsNullOrEmpty(id)));

    /// <summary>
    /// Updates known TVs with what the network announced (new address, new name) and returns the list
    /// to show: every announced TV, plus known TVs that are manual or paired but were not announced.
    /// Returns true in <paramref name="changed"/> when the known list must be saved.
    /// </summary>
    public static List<TvEntry> Merge(List<KnownTv> known, List<TvEntry> announced, out bool changed)
    {
        changed = false;
        var result = new List<TvEntry>();
        var shown = new HashSet<KnownTv>();
        foreach (var tv in announced)
        {
            var k = Find(known, tv.Id, tv.Address);
            if (k != null)
            {
                changed |= Update(k, tv.Id, tv.Name, tv.Address, tv.Port);
                shown.Add(k);
            }
            result.Add(tv with { Paired = k?.Paired == true, LastUsed = k?.LastUsed, Manual = k?.Manual == true });
        }
        foreach (var k in known.Where(k => !shown.Contains(k) && (k.Manual || k.Paired)))
        {
            result.Add(new TvEntry(string.IsNullOrEmpty(k.Name) ? k.Address : k.Name, k.Address, k.Port,
                string.IsNullOrEmpty(k.Id) ? null : k.Id, k.Manual, k.Paired, k.LastUsed, Online: false));
        }
        return Order(result);
    }

    /// <summary>Last used first, then the rest by name.</summary>
    public static List<TvEntry> Order(IEnumerable<TvEntry> tvs) =>
        tvs.OrderByDescending(t => t.LastUsed ?? DateTime.MinValue)
            .ThenBy(t => t.Name, StringComparer.CurrentCultureIgnoreCase)
            .ToList();

    /// <summary>A TV answered at this address with this id and name.</summary>
    public static bool Update(KnownTv k, string? id, string? name, string address, int port)
    {
        var changed = false;
        if (!string.IsNullOrEmpty(id) && k.Id != id)
        {
            k.Id = id;
            changed = true;
        }
        if (!string.IsNullOrWhiteSpace(name) && k.Name != name)
        {
            k.Name = name;
            changed = true;
        }
        if (k.Address != address || k.Port != port)
        {
            k.Address = address;
            k.Port = port;
            changed = true;
        }
        return changed;
    }

    /// <summary>Remembers a TV that just started showing this computer.</summary>
    public static KnownTv RecordCast(List<KnownTv> known, TvEntry tv, string? id, string? name, DateTime now)
    {
        var k = Find(known, id ?? tv.Id, tv.Address);
        if (k == null)
        {
            k = new KnownTv { Manual = tv.Manual };
            known.Add(k);
        }
        Update(k, id ?? tv.Id, name ?? tv.Name, tv.Address, tv.Port);
        k.LastUsed = now;
        k.Paired = true;
        return k;
    }

    /// <summary>Known TVs whose address must be looked for: they have an id and were not announced.</summary>
    public static List<KnownTv> Missing(List<KnownTv> known, List<TvEntry> announced) =>
        known.Where(k => !string.IsNullOrEmpty(k.Id) && (k.Manual || k.Paired)
                         && !announced.Any(a => a.Id == k.Id))
            .ToList();

    /// <summary>The most recently used TV among those that answered, to preselect it.</summary>
    public static TvEntry? Preselect(List<TvEntry> tvs) =>
        tvs.Where(t => t.Online && t.LastUsed != null).OrderByDescending(t => t.LastUsed).FirstOrDefault();

    /// <summary>"hoy 10:32", "ayer 15:05", or "12/03/2026".</summary>
    public static string When(DateTime when, DateTime now)
    {
        if (when.Date == now.Date)
        {
            return "hoy " + when.ToString("HH:mm");
        }
        if (when.Date == now.Date.AddDays(-1))
        {
            return "ayer " + when.ToString("HH:mm");
        }
        return when.ToString("dd/MM/yyyy");
    }
}
