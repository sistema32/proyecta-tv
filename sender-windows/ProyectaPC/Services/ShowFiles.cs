using System.IO;

namespace ProyectaPC.Services;

/// <summary>Which files the TV can show, with the same limits the TV applies (see ShowRequest on the TV).</summary>
public static class ShowFiles
{
    public const int MaxFiles = 50;
    public const long MaxFileBytes = 200L * 1024 * 1024;
    public const long MaxTotalBytes = 500L * 1024 * 1024;

    public static readonly string[] Pictures = { ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp" };
    public static readonly string[] Documents = { ".pdf" };
    public static readonly string[] Videos = { ".mp4", ".m4v", ".webm", ".mkv", ".3gp" };

    /// <summary>For the file picker.</summary>
    public static string DialogFilter =>
        "Fotos, PDF y videos|" + string.Join(";", Pictures.Concat(Documents).Concat(Videos).Select(e => "*" + e)) +
        "|Fotos|" + string.Join(";", Pictures.Select(e => "*" + e)) +
        "|PDF|*.pdf" +
        "|Videos|" + string.Join(";", Videos.Select(e => "*" + e));

    public static bool IsSupported(string path)
    {
        var ext = Path.GetExtension(path).ToLowerInvariant();
        return Pictures.Contains(ext) || Documents.Contains(ext) || Videos.Contains(ext);
    }

    /// <summary>
    /// Keeps the files the TV can show, in order, and explains what was left out.
    /// Returns null in <paramref name="error"/> when every file can be sent.
    /// </summary>
    public static List<(string Path, long Size)> Check(IEnumerable<string> paths, Func<string, long> sizeOf, out string? error)
    {
        var result = new List<(string, long)>();
        var skipped = new List<string>();
        long total = 0;
        foreach (var path in paths.Distinct(StringComparer.OrdinalIgnoreCase))
        {
            var name = Path.GetFileName(path);
            if (!IsSupported(path))
            {
                skipped.Add($"{name}: la TV solo muestra fotos, PDF y videos.");
                continue;
            }
            var size = sizeOf(path);
            if (size <= 0)
            {
                skipped.Add($"{name}: está vacío.");
                continue;
            }
            if (size > MaxFileBytes)
            {
                skipped.Add($"{name}: pesa más de 200 MB.");
                continue;
            }
            if (result.Count >= MaxFiles)
            {
                skipped.Add($"{name}: se pueden enviar hasta {MaxFiles} archivos a la vez.");
                continue;
            }
            if (total + size > MaxTotalBytes)
            {
                skipped.Add($"{name}: en total se pueden enviar hasta 500 MB.");
                continue;
            }
            total += size;
            result.Add((path, size));
        }
        error = skipped.Count == 0 ? null : "No se enviarán:\n" + string.Join("\n", skipped);
        return result;
    }

    /// <summary>"2,4 MB"</summary>
    public static string Size(long bytes) => bytes switch
    {
        < 1024 * 1024 => $"{Math.Max(1, bytes / 1024)} KB",
        < 1024L * 1024 * 1024 => $"{bytes / (1024.0 * 1024):0.#} MB",
        _ => $"{bytes / (1024.0 * 1024 * 1024):0.##} GB",
    };
}
