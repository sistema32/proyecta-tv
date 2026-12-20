using ProyectaPC.Services;
using Xunit;

public class RoomCodeTests
{
    public static IEnumerable<object[]> Vectors() =>
        File.ReadAllLines(Path.Combine(AppContext.BaseDirectory, "roomcode-vectors.txt"))
            .Where(l => l.Length > 0 && !l.StartsWith('#'))
            .Select(l => l.Split(' '))
            .Select(p => new object[] { p[0], p[1] });

    [Theory]
    [MemberData(nameof(Vectors))]
    public void MatchesTheTv(string ip, string code)
    {
        Assert.Equal(code, RoomCode.FromIp(ip));
    }

    [Theory]
    [MemberData(nameof(Vectors))]
    public void RoundTripsOnTheSameNetwork(string ip, string code)
    {
        var parts = ip.Split('.');
        var ownIp = $"{parts[0]}.{parts[1]}.9.9";
        Assert.Equal(ip, RoomCode.ToIp(code, ownIp, out var error));
        Assert.Null(error);
        // Lower case, without the dash, with spaces
        Assert.Equal(ip, RoomCode.ToIp(" " + code.Replace("-", "").ToLowerInvariant() + " ", ownIp, out _));
    }

    [Fact]
    public void CatchesTypos()
    {
        Assert.Null(RoomCode.ToIp("26-TF", "192.168.1.10", out var error));
        Assert.NotNull(error);
    }

    [Fact]
    public void NeedsOwnNetwork()
    {
        Assert.Null(RoomCode.ToIp("26-TE", null, out var error));
        Assert.NotNull(error);
    }

    [Theory]
    [InlineData("K7-4F", true)]
    [InlineData("k74f", true)]
    [InlineData("192.168.1.50", false)]
    [InlineData("K7-4", false)]
    [InlineData("01-OI", false)]
    public void RecognisesCodes(string text, bool expected)
    {
        Assert.Equal(expected, RoomCode.LooksLikeCode(text));
    }
}
