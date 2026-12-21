using System.Net.Http;
using System.Net.Sockets;
using ProyectaPC.Services;
using Xunit;

public class ReceiverClientTests
{
    [Fact]
    public void RefusedMeansAppClosed()
    {
        var ex = new HttpRequestException("x", new SocketException((int)SocketError.ConnectionRefused));
        Assert.Contains("no está abierta", ReceiverClient.ExplainFailure(ex, "Sala 3", "10.0.0.7"));
    }

    [Fact]
    public void UnreachableMeansOtherNetwork()
    {
        var ex = new HttpRequestException("x", new SocketException((int)SocketError.HostUnreachable));
        Assert.Contains("No hay ruta", ReceiverClient.ExplainFailure(ex, "Sala 3", "10.0.0.7"));
    }

    [Fact]
    public void SilenceMentionsClientIsolation()
    {
        var msg = ReceiverClient.ExplainFailure(new TaskCanceledException(), "Sala 3", "10.0.0.7");
        Assert.Contains("aislamiento de clientes", msg);
    }
}

public class ShowCacheClientTests
{
    [Fact]
    public void ReadsWhatTheTvAlreadyHas()
    {
        var answer = (System.Text.Json.Nodes.JsonObject)System.Text.Json.Nodes.JsonNode.Parse("{\"session\":\"s\",\"have\":[0,2,\"x\"]}")!;
        Assert.Equal(new[] { 0, 2 }, ReceiverClient.AlreadyOnTv(answer).OrderBy(i => i));
        Assert.Empty(ReceiverClient.AlreadyOnTv(new System.Text.Json.Nodes.JsonObject()));
    }

    [Fact]
    public async Task HashesFiles()
    {
        var path = Path.GetTempFileName();
        await File.WriteAllTextAsync(path, "12345");
        Assert.Equal("5994471abb01112afcc18159f6cc74b4f511b99806da59b3caf5a9c173cacfc5", await ReceiverClient.Sha256Async(path));
        File.Delete(path);
    }
}

public class CommonScreenTests
{
    [Fact]
    public void FollowsTheTvsWhenTheyAgree()
    {
        Assert.Equal("freeze", ProyectaPC.Services.ReceiverClient.CommonScreen(new[] { "freeze" }));
        Assert.Equal("black", ProyectaPC.Services.ReceiverClient.CommonScreen(new[] { "black", "black" }));
        Assert.Null(ProyectaPC.Services.ReceiverClient.CommonScreen(new[] { "black", "live" }));
        Assert.Null(ProyectaPC.Services.ReceiverClient.CommonScreen(Array.Empty<string>()));
    }
}

public class JsonBodyTests
{
    [Fact]
    public void SaysHowLongItIs()
    {
        using var body = ProyectaPC.Services.ReceiverClient.JsonBody(new { mode = "black" });
        Assert.Equal("{\"mode\":\"black\"}", body.ReadAsStringAsync().Result);
        Assert.Equal(16, body.Headers.ContentLength);
    }
}
