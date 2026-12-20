using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace ProyectaPC.Services;

/// <summary>Information a Proyecta TV receiver reports about itself (GET /api/v1/info).</summary>
public sealed class ReceiverInfo
{
    [JsonPropertyName("name")] public string Name { get; set; } = "";
    [JsonPropertyName("id")] public string Id { get; set; } = "";
    [JsonPropertyName("state")] public string State { get; set; } = "";
    [JsonPropertyName("lastError")] public string? LastError { get; set; }
}

public sealed class ReceiverResponse
{
    [JsonPropertyName("state")] public string State { get; set; } = "";
    [JsonPropertyName("message")] public string? Message { get; set; }
}

/// <summary>Talks to the control server of a Proyecta TV receiver. See PROTOCOL.md.</summary>
public sealed class ReceiverClient
{
    public const int DefaultPort = 47900;

    // TVs are on the local network: never go through a system proxy.
    private static readonly HttpClient Http = new(new HttpClientHandler { UseProxy = false })
    {
        Timeout = TimeSpan.FromSeconds(5),
    };

    private readonly string _baseUrl;

    public ReceiverClient(string host, int port = DefaultPort)
    {
        var h = IPAddress.TryParse(host, out var ip) && ip.AddressFamily == System.Net.Sockets.AddressFamily.InterNetworkV6
            ? $"[{host}]" : host;
        _baseUrl = $"http://{h}:{port}";
    }

    public async Task<ReceiverInfo?> GetInfoAsync(CancellationToken ct = default)
    {
        return await Http.GetFromJsonAsync<ReceiverInfo>(_baseUrl + "/api/v1/info", ct);
    }

    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> CastAsync(string senderName, CancellationToken ct = default)
    {
        var resp = await Http.PostAsJsonAsync(_baseUrl + "/api/v1/cast",
            new { sender = senderName, port = 47989, app = "Desktop" }, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> StopAsync(CancellationToken ct = default)
    {
        var resp = await Http.PostAsync(_baseUrl + "/api/v1/stop", null, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    private static async Task<ReceiverResponse> ReadBody(HttpResponseMessage resp, CancellationToken ct)
    {
        try
        {
            return await resp.Content.ReadFromJsonAsync<ReceiverResponse>(cancellationToken: ct) ?? new ReceiverResponse();
        }
        catch (JsonException)
        {
            return new ReceiverResponse { State = "error", Message = "Respuesta no válida de la TV" };
        }
    }
}
