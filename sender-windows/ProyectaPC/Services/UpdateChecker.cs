using System.Net.Http;
using System.Net.Http.Json;
using System.Text.Json.Serialization;

namespace ProyectaPC.Services;

/// <summary>Looks for a newer published version of Proyecta, at most once a day.</summary>
public static class UpdateChecker
{
    public const string DefaultUrl = "https://api.github.com/repos/sistema32/proyecta-tv/releases/latest";

    public sealed record Update(string Version, string Url);

    private sealed class Release
    {
        [JsonPropertyName("tag_name")] public string TagName { get; set; } = "";
        [JsonPropertyName("html_url")] public string HtmlUrl { get; set; } = "";
        [JsonPropertyName("draft")] public bool Draft { get; set; }
        [JsonPropertyName("prerelease")] public bool Prerelease { get; set; }
    }

    /// <summary>Returns the newer version, or null if there is none or it cannot be checked.</summary>
    public static async Task<Update?> CheckAsync(AppSettings settings, Version current)
    {
        if (settings.LastUpdateCheck is { } last && DateTime.UtcNow - last < TimeSpan.FromHours(20))
        {
            return null;
        }
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("ProyectaPC/" + current.ToString(3));
            var release = await http.GetFromJsonAsync<Release>(settings.UpdateUrl ?? DefaultUrl);
            settings.LastUpdateCheck = DateTime.UtcNow;
            settings.Save();
            if (release == null || release.Draft || release.Prerelease)
            {
                return null;
            }
            var tag = release.TagName.TrimStart('v', 'V');
            return Version.TryParse(tag, out var latest) && latest > current
                ? new Update(tag, release.HtmlUrl)
                : null;
        }
        catch (Exception)
        {
            // Offline, or the releases are not public: say nothing
            return null;
        }
    }
}
