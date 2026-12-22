using System.IO;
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
    /// <summary>While streaming this computer: an app someone asked for in the TV's menu.</summary>
    [JsonPropertyName("appRequest")] public AppRequestInfo? AppRequest { get; set; }
    /// <summary>While the TV shows files: which slide, and whether it is this computer's slideshow.</summary>
    [JsonPropertyName("show")] public ShowInfo? Show { get; set; }
    /// <summary>The app version on the TV (for the IT inventory).</summary>
    [JsonPropertyName("version")] public string? Version { get; set; }
    /// <summary>Hours of use, "07:30-18:30/12345", or "" for always.</summary>
    [JsonPropertyName("schedule")] public string? Schedule { get; set; }
    /// <summary>Use in the last 7 days.</summary>
    [JsonPropertyName("usage")] public UsageInfo? Usage { get; set; }
    /// <summary>Hardware video decoders the TV declares (split screen needs two).</summary>
    [JsonPropertyName("decoders")] public DecodersInfo? Decoders { get; set; }
    /// <summary>Countdown and message on the TV.</summary>
    [JsonPropertyName("overlay")] public OverlayInfo? Overlay { get; set; }
}

public sealed class AppRequestInfo
{
    [JsonPropertyName("id")] public long Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = "";
}

public sealed class DecodersInfo
{
    [JsonPropertyName("avc")] public int Avc { get; set; }
    [JsonPropertyName("hevc")] public int Hevc { get; set; }
}

public sealed class UsageInfo
{
    [JsonPropertyName("casts")] public int Casts { get; set; }
    [JsonPropertyName("minutes")] public int Minutes { get; set; }
    [JsonPropertyName("shows")] public int Shows { get; set; }
}

public sealed class TeacherStatus
{
    /// <summary>True when this computer is the teacher's.</summary>
    [JsonPropertyName("teacher")] public bool Teacher { get; set; }
    /// <summary>The teacher's computer, when there is one.</summary>
    [JsonPropertyName("name")] public string? Name { get; set; }
    [JsonPropertyName("requests")] public List<TeacherRequest>? Requests { get; set; }
    /// <summary>Who is on the TV now, and whether it is this computer.</summary>
    [JsonPropertyName("showing")] public string? Showing { get; set; }
    [JsonPropertyName("showingMine")] public bool ShowingMine { get; set; }
}

public sealed class TeacherRequest
{
    [JsonPropertyName("id")] public string Id { get; set; } = "";
    [JsonPropertyName("sender")] public string Sender { get; set; } = "";
}

public sealed class OverlayInfo
{
    /// <summary>Seconds left on the countdown; 0 with none.</summary>
    [JsonPropertyName("timerLeft")] public int TimerLeft { get; set; }
    [JsonPropertyName("message")] public string Message { get; set; } = "";
}

public sealed class ShowInfo
{
    [JsonPropertyName("index")] public int Index { get; set; }
    [JsonPropertyName("count")] public int Count { get; set; }
    [JsonPropertyName("paused")] public bool Paused { get; set; }
    [JsonPropertyName("mine")] public bool Mine { get; set; }
    /// <summary>Only for this computer's slideshow: [file, page] of each slide.</summary>
    [JsonPropertyName("slides")] public List<int[]>? Slides { get; set; }
    /// <summary>Only for this computer's slideshow: the names of its files, in order.</summary>
    [JsonPropertyName("files")] public List<string>? Files { get; set; }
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

    // Uploads are limited by the cancellation token of each transfer, not by a fixed timeout
    private static readonly HttpClient UploadHttp = new(new HttpClientHandler { UseProxy = false })
    {
        Timeout = Timeout.InfiniteTimeSpan,
    };

    // Waiting for slide keys holds the request open for up to 25 s
    private static readonly HttpClient KeysHttp = new(new HttpClientHandler { UseProxy = false })
    {
        Timeout = TimeSpan.FromSeconds(40),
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

    /// <summary>Asks the TV to connect to this PC's Sunshine on that port (the second one shows other content).</summary>
    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> CastAsync(string senderName, CancellationToken ct = default,
        int? port = null)
    {
        using var content = JsonBody(new { sender = senderName, port = port ?? SunshineManager.DefaultPort, app = "Desktop" });
        var resp = await Http.PostAsync(_baseUrl + "/api/v1/cast", content, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> StopAsync(CancellationToken ct = default)
    {
        var resp = await Http.PostAsync(_baseUrl + "/api/v1/stop", null, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    /// <summary>mode: live, black or freeze.</summary>
    /// <summary>Tells the TV which apps it may ask to open here, and which request was handled (0 if none).</summary>
    public async Task<HttpStatusCode> SetAppsAsync(IEnumerable<string> names, long done, CancellationToken ct = default)
    {
        using var content = JsonBody(new { apps = names.ToArray(), done });
        using var resp = await Http.PostAsync(_baseUrl + "/api/v1/apps", content, ct);
        return resp.StatusCode;
    }

    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> SetScreenAsync(string mode, CancellationToken ct = default)
    {
        using var content = JsonBody(new { mode });
        var resp = await Http.PostAsync(_baseUrl + "/api/v1/screen", content, ct);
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

    /// <summary>
    /// Asks the TV to show files. The first time, someone accepts on the TV (up to a minute) and the
    /// answer brings a token so that this computer is not asked again.
    /// </summary>
    public async Task<(HttpStatusCode Status, JsonObject Body)> StartShowAsync(string senderName,
        IEnumerable<(string Name, long Size)> files, int intervalSeconds, string? token, CancellationToken ct = default,
        IReadOnlyList<string?>? sha256s = null, bool append = false)
    {
        var list = files.Select((f, i) =>
        {
            var o = new JsonObject { ["name"] = f.Name, ["size"] = f.Size };
            if (sha256s != null && i < sha256s.Count && !string.IsNullOrEmpty(sha256s[i]))
            {
                o["sha256"] = sha256s[i];
            }
            return (JsonNode)o;
        }).ToArray();
        var request = new JsonObject
        {
            ["sender"] = senderName,
            ["interval"] = intervalSeconds,
            ["files"] = new JsonArray(list),
        };
        if (append)
        {
            // Into this computer's slideshow on screen
            request["append"] = true;
        }
        if (!string.IsNullOrEmpty(token))
        {
            request["token"] = token;
        }
        using var content = new StringContent(request.ToJsonString(), System.Text.Encoding.UTF8, "application/json");
        var resp = await SlowHttp.PostAsync(_baseUrl + "/api/v1/show", content, ct);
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

    /// <summary>The indexes the TV already has from a recent show (the "have" list of the answer).</summary>
    public static HashSet<int> AlreadyOnTv(JsonObject showAnswer)
    {
        var have = new HashSet<int>();
        if (showAnswer["have"] is JsonArray a)
        {
            foreach (var n in a)
            {
                try
                {
                    have.Add(n!.GetValue<int>());
                }
                catch (Exception e) when (e is InvalidOperationException or FormatException or NullReferenceException)
                {
                    // Not a number: ignore it
                }
            }
        }
        return have;
    }

    /// <summary>SHA-256 of a file, lowercase hex: the TV keeps recent files by it.</summary>
    public static async Task<string> Sha256Async(string path, CancellationToken ct = default)
    {
        await using var f = File.OpenRead(path);
        using var sha = System.Security.Cryptography.SHA256.Create();
        return Convert.ToHexString(await sha.ComputeHashAsync(f, ct)).ToLowerInvariant();
    }

    /// <summary>Sends one file; <paramref name="progress"/> receives the bytes sent so far.</summary>
    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> UploadFileAsync(string session, int index,
        string path, IProgress<long>? progress, CancellationToken ct = default)
    {
        await using var file = File.OpenRead(path);
        using var content = new ProgressContent(file, progress);
        content.Headers.ContentLength = file.Length;
        content.Headers.ContentType = new System.Net.Http.Headers.MediaTypeHeaderValue("application/octet-stream");
        var resp = await UploadHttp.PutAsync($"{_baseUrl}/api/v1/show/file?s={Uri.EscapeDataString(session)}&i={index}", content, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    /// <summary>action: start, next, prev, pause, stop, or goto with <paramref name="index"/> (from 0).</summary>
    public async Task<(HttpStatusCode Status, ReceiverResponse Body)> ShowControlAsync(string session, string action,
        CancellationToken ct = default, int? index = null)
    {
        var request = new JsonObject { ["session"] = session, ["action"] = action };
        if (index is int i)
        {
            request["index"] = i;
        }
        using var content = new StringContent(request.ToJsonString(), System.Text.Encoding.UTF8, "application/json");
        var resp = await Http.PostAsync(_baseUrl + "/api/v1/show/control", content, ct);
        return (resp.StatusCode, await ReadBody(resp, ct));
    }

    /// <summary>
    /// Puts a countdown and/or a message on the TV. timerSeconds: 0 removes the countdown, null keeps
    /// it. message: "" removes it, null keeps it. Allowed while this computer casts or shows files,
    /// or with the token from an earlier show; otherwise the TV asks (up to a minute).
    /// </summary>
    public async Task<(HttpStatusCode Status, JsonObject Body)> SetOverlayAsync(string senderName, string? token,
        int? timerSeconds, string? message, int messageSeconds = 15, CancellationToken ct = default)
    {
        var request = new JsonObject { ["sender"] = senderName };
        if (!string.IsNullOrEmpty(token))
        {
            request["token"] = token;
        }
        if (timerSeconds is int t)
        {
            request["timer"] = t;
        }
        if (message != null)
        {
            request["message"] = message;
            request["messageSeconds"] = messageSeconds;
        }
        using var content = new StringContent(request.ToJsonString(), System.Text.Encoding.UTF8, "application/json");
        var resp = await SlowHttp.PostAsync(_baseUrl + "/api/v1/overlay", content, ct);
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

    /// <summary>
    /// Waits (up to about 25 s) for slide keys pressed on the TV remote or sent by a phone. Only the
    /// computer casting to the TV gets them; others get 409. Returns the keys, possibly none.
    /// </summary>
    public async Task<(HttpStatusCode Status, IReadOnlyList<string> Keys)> WaitKeysAsync(CancellationToken ct = default)
    {
        var resp = await KeysHttp.GetAsync(_baseUrl + "/api/v1/keys", ct);
        var keys = new List<string>();
        if (resp.IsSuccessStatusCode)
        {
            try
            {
                if (JsonNode.Parse(await resp.Content.ReadAsStringAsync(ct)) is JsonObject o && o["keys"] is JsonArray a)
                {
                    keys.AddRange(a.Select(k => k?.GetValue<string>() ?? "").Where(k => k.Length > 0));
                }
            }
            catch (Exception e) when (e is JsonException or InvalidOperationException or FormatException)
            {
                // Nothing usable: no keys
            }
        }
        return (resp.StatusCode, keys);
    }

    /// <summary>Teacher mode: whether this computer is the teacher's, and students waiting to show their screen.</summary>
    public async Task<TeacherStatus?> GetTeacherStatusAsync(CancellationToken ct = default)
    {
        return await Http.GetFromJsonAsync<TeacherStatus>(_baseUrl + "/api/v1/teacher", ct);
    }

    /// <summary>action: claim (may wait for approval on the TV), release, accept or reject (with <paramref name="id"/>).</summary>
    public async Task<(HttpStatusCode Status, JsonObject Body)> TeacherAsync(string action, string senderName,
        string? token = null, string? id = null, CancellationToken ct = default)
    {
        var request = new JsonObject { ["action"] = action, ["sender"] = senderName };
        if (!string.IsNullOrEmpty(token))
        {
            request["token"] = token;
        }
        if (id != null)
        {
            request["id"] = id;
        }
        using var content = new StringContent(request.ToJsonString(), System.Text.Encoding.UTF8, "application/json");
        var resp = await SlowHttp.PostAsync(_baseUrl + "/api/v1/teacher", content, ct);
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

    /// <summary>Streams a file and reports how much has been sent.</summary>
    private sealed class ProgressContent : HttpContent
    {
        private readonly Stream _source;
        private readonly IProgress<long>? _progress;

        public ProgressContent(Stream source, IProgress<long>? progress)
        {
            _source = source;
            _progress = progress;
        }

        protected override async Task SerializeToStreamAsync(Stream stream, TransportContext? context)
        {
            var buffer = new byte[81920];
            long sent = 0;
            int read;
            while ((read = await _source.ReadAsync(buffer)) > 0)
            {
                await stream.WriteAsync(buffer.AsMemory(0, read));
                sent += read;
                _progress?.Report(sent);
            }
        }

        protected override bool TryComputeLength(out long length)
        {
            length = _source.Length;
            return true;
        }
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

    /// <summary>
    /// A JSON body with its length. PostAsJsonAsync sends JSON in chunks with no length, which
    /// Proyecta TV 0.7 and older read as an empty body: "Pantalla negra" and "Congelar" were
    /// refused and the TV did not get the computer's name.
    /// </summary>
    public static StringContent JsonBody(object value) =>
        new(System.Text.Json.JsonSerializer.Serialize(value), System.Text.Encoding.UTF8, "application/json");

    /// <summary>
    /// The screen mode (live, black, freeze) every TV showing this computer reports, or null when
    /// there are none or they differ: then the computer's buttons keep what it set itself.
    /// </summary>
    public static string? CommonScreen(IReadOnlyCollection<string> screens) =>
        screens.Count > 0 && screens.All(s => s == screens.First()) ? screens.First() : null;
}
