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
