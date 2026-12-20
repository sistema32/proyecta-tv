namespace ProyectaPC.Services;

/// <summary>
/// Turns the short room code shown on the TV (for example "K7-4F") back into the TV's IP address.
/// The code holds the last two parts of the TV's IPv4 address plus a 4-bit check; the first two
/// parts come from this computer's own address. Same encoding as RoomCode.java in the TV app.
/// </summary>
public static class RoomCode
{
    public const string Alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    public static bool LooksLikeCode(string text)
    {
        var t = Normalize(text);
        return t.Length == 4 && t.All(c => Alphabet.Contains(c));
    }

    /// <summary>Returns the TV's IP address, or null with a reason in <paramref name="error"/>.</summary>
    public static string? ToIp(string code, string? ownIp, out string? error)
    {
        error = null;
        var t = Normalize(code);
        if (t.Length != 4 || !t.All(c => Alphabet.Contains(c)))
        {
            error = "El código de sala tiene 4 letras o números, por ejemplo K7-4F.";
            return null;
        }
        var value = 0;
        foreach (var c in t)
        {
            value = (value << 5) | Alphabet.IndexOf(c);
        }
        var a = (value >> 12) & 255;
        var b = (value >> 4) & 255;
        if ((value & 15) != Check(a, b))
        {
            error = "Ese código no es válido. Revisa que esté igual al que muestra la TV.";
            return null;
        }
        var parts = ownIp?.Split('.');
        if (parts == null || parts.Length != 4)
        {
            error = "Este computador no tiene una dirección de red.";
            return null;
        }
        return $"{parts[0]}.{parts[1]}.{a}.{b}";
    }

    /// <summary>The code for an address; used by tests to check both apps agree.</summary>
    public static string? FromIp(string ip)
    {
        var parts = ip.Split('.');
        if (parts.Length != 4 || !int.TryParse(parts[2], out var a) || !int.TryParse(parts[3], out var b)
            || a is < 0 or > 255 || b is < 0 or > 255)
        {
            return null;
        }
        var value = (a << 12) | (b << 4) | Check(a, b);
        var chars = new char[4];
        for (var i = 0; i < 4; i++)
        {
            chars[i] = Alphabet[(value >> ((3 - i) * 5)) & 31];
        }
        return $"{chars[0]}{chars[1]}-{chars[2]}{chars[3]}";
    }

    private static int Check(int a, int b) => (a * 31 + b * 17 + 11) & 15;

    private static string Normalize(string text) =>
        new string(text.Trim().ToUpperInvariant().Where(c => c != '-' && c != ' ').ToArray());
}
