namespace ProyectaPC.Services;

/// <summary>What the TV accepts, and how its answer reads.</summary>
public static class OverlayLimits
{
    public const int MaxTimerSeconds = 3 * 60 * 60;
    public const int MaxMessage = 140;

    public static string Describe(int timerLeft, string message)
    {
        var parts = new List<string>();
        if (timerLeft > 0)
        {
            parts.Add($"Temporizador: quedan {Clock(timerLeft)}");
        }
        if (message.Length > 0)
        {
            parts.Add($"Aviso: «{message}»");
        }
        return parts.Count == 0 ? "No hay temporizador ni aviso en la TV." : "Listo. " + string.Join(" · ", parts) + ".";
    }

    public static string Clock(int seconds) => seconds >= 3600
        ? $"{seconds / 3600}:{seconds / 60 % 60:00}:{seconds % 60:00}"
        : $"{seconds / 60}:{seconds % 60:00}";
}
