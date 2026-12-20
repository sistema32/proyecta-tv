using System.Net;
using System.Net.Http;
using ProyectaPC.Services;
using Xunit;

public class SlideKeysTests
{
    [Fact]
    public void OnlyArrowsAndPageKeys()
    {
        Assert.Equal((ushort)0x27, SlideKeys.VirtualKey("right"));
        Assert.Equal((ushort)0x25, SlideKeys.VirtualKey("left"));
        Assert.Equal((ushort)0x22, SlideKeys.VirtualKey("pagedown"));
        Assert.Equal((ushort)0x21, SlideKeys.VirtualKey("pageup"));
        Assert.Null(SlideKeys.VirtualKey("enter"));
        Assert.Null(SlideKeys.VirtualKey("a"));
    }

    [Fact]
    public async Task PressesKeysUntilTheTvSaysStop()
    {
        var answers = new Queue<object>(new object[]
        {
            (HttpStatusCode.OK, (IReadOnlyList<string>)new[] { "right", "delete", "left" }),
            new HttpRequestException("Wi-Fi"),
            (HttpStatusCode.OK, (IReadOnlyList<string>)Array.Empty<string>()),
            (HttpStatusCode.OK, (IReadOnlyList<string>)new[] { "pagedown" }),
            (HttpStatusCode.Conflict, (IReadOnlyList<string>)Array.Empty<string>()),
        });
        var pressed = new List<string>();
        await SlideKeys.ListenAsync(_ =>
        {
            var a = answers.Dequeue();
            if (a is Exception e)
            {
                throw e;
            }
            return Task.FromResult(((HttpStatusCode, IReadOnlyList<string>))a);
        }, pressed.Add, CancellationToken.None, TimeSpan.FromMilliseconds(1));
        Assert.Equal(new[] { "right", "left", "pagedown" }, pressed);
        Assert.Empty(answers);
    }

    [Fact]
    public async Task StopsWhenCancelled()
    {
        using var cts = new CancellationTokenSource();
        var task = SlideKeys.ListenAsync(async ct =>
        {
            await Task.Delay(Timeout.Infinite, ct);
            return (HttpStatusCode.OK, (IReadOnlyList<string>)Array.Empty<string>());
        }, _ => { }, cts.Token);
        cts.Cancel();
        await task.WaitAsync(TimeSpan.FromSeconds(5));
    }

    [Fact]
    public void DescribesTheOverlay()
    {
        Assert.Equal("4:05", OverlayLimits.Clock(245));
        Assert.Equal("1:02:03", OverlayLimits.Clock(3723));
        Assert.Equal("Listo. Temporizador: quedan 5:00 · Aviso: «Página 42».", OverlayLimits.Describe(300, "Página 42"));
        Assert.Equal("No hay temporizador ni aviso en la TV.", OverlayLimits.Describe(0, ""));
    }
}
