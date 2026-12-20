using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization;

namespace ProyectaPC.Services;

/// <summary>Information a Proyecta TV receiver reports about itself (GET /api/v1/info).</summary>
public sealed class ReceiverInfo
{
    [JsonPropertyName("name")] public string Name { get; set; } = "";
    [JsonPropertyName("id")] public string Id { get; set; } = "";
    /// <summary>idle, connecting, pairing, streaming, or waiting_approval (only for the PC that is waiting).</summary>
    [JsonPropertyName("state")] public string State { get; set; } = "";
    [JsonPropertyName("lastError")] public string? LastError { get; set; }
    [JsonPropertyName("roomCode")] public string? RoomCode { get; set; }
    /// <summary>While streaming: live, black or freeze.</summary>
    [JsonPropertyName("screen")] public string? Screen { get; set; }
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

    // Changing settings without an administrator PIN waits for someone to accept on the TV
    private static readonly HttpClient SlowHttp = new(new HttpClientHandler { UseProxy = false })
    {
        Timeout = TimeSpan.FromSeconds(75),
    };

    private readonly string _baseUrl;

    public ReceiverClient(string host, int port = DefaultPort)
    {
        var h = IPAddress.TryParse(host, out var ip) && ip.AddressFamily == AddressFamily.InterNetworkV6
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

    /// <summary>mode: live, black or freeze.</summary>
    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> SetScreenAsync(string mode, CancellationToken ct = default)
    {
        var resp = await Http.PostAsJsonAsync(_baseUrl + "/api/v1/screen", new { mode }, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    /// <summary>Sends settings to the TV (see TvConfig). Can wait up to a minute for approval on the TV.</summary>
    public async Task<(HttpStatusCode Status, JsonObject Body)> ConfigureAsync(JsonObject config, CancellationToken ct = default)
    {
        using var content = new StringContent(config.ToJsonString(), System.Text.Encoding.UTF8, "application/json");
        var resp = await SlowHttp.PostAsync(_baseUrl + "/api/v1/config", content, ct);
        JsonObject body;
        try
        {
            body = JsonNode.Parse(await resp.Content.ReadAsStringAsync(ct)) as JsonObject ?? new JsonObject();
        }
        catch (JsonException)
        {
            body = new JsonObject { ["message"] = "Respuesta no válida de la TV" };
        }
        return (resp.StatusCode, body);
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

    /// <summary>
    /// Explains why a TV could not be reached. A refused connection means the TV is there but the
    /// app is closed; no answer at all usually means it is off, on another network, or that the
    /// network keeps devices apart ("client isolation", common on school Wi-Fi).
    /// </summary>
    public static string ExplainFailure(Exception ex, string tvName, string address)
    {
        var socket = ex as SocketException ?? ex.InnerException as SocketException
                     ?? ex.InnerException?.InnerException as SocketException;
        if (socket?.SocketErrorCode == SocketError.ConnectionRefused)
        {
            return $"{tvName} ({address}) está en la red, pero la app Proyecta TV no está abierta. Ábrela en la TV y vuelve a intentarlo.";
        }
        if (socket?.SocketErrorCode is SocketError.HostUnreachable or SocketError.NetworkUnreachable)
        {
            return $"No hay ruta hacia {tvName} ({address}). Revisa que este computador y la TV estén en la misma red.";
        }
        return $"{tvName} ({address}) no respondió. Puede estar apagada o en otra red, o la red puede estar " +
               "bloqueando la comunicación entre equipos (aislamiento de clientes, común en Wi-Fi de colegios). " +
               "Prueba con la red cableada o pide a TI que permita la comunicación entre equipos.";
    }
}
