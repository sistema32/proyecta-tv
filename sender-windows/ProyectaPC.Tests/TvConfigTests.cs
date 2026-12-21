using System.Text.Json.Nodes;
using ProyectaPC.Services;
using Xunit;

public class TvConfigTests
{
    [Fact]
    public void RoundTripsEveryField()
    {
        var c = new TvConfig
        {
            Name = " Sala 3 ", Quality = "smooth", Audio = "pc", Image = "fill", Takeover = "ask",
            Autostart = true, Screensaver = false, NewAdminPin = "2468",
        };
        var json = c.ToJson();
        Assert.Equal("Sala 3", (string?)json["name"]);
        var back = TvConfig.FromJson(json);
        Assert.Equal("smooth", back.Quality);
        Assert.Equal("pc", back.Audio);
        Assert.Equal("fill", back.Image);
        Assert.Equal("ask", back.Takeover);
        Assert.True(back.Autostart);
        Assert.False(back.Screensaver);
        Assert.Equal("2468", back.NewAdminPin);
    }

    [Fact]
    public void LeavesOutUnsetFields()
    {
        var json = new TvConfig { Audio = "tv" }.ToJson();
        Assert.Single(json);
    }

    [Theory]
    [InlineData("{\"quality\":\"ultra\"}")]
    [InlineData("{\"audio\":\"both\"}")]
    [InlineData("{\"image\":\"zoom\"}")]
    [InlineData("{\"takeover\":\"maybe\"}")]
    [InlineData("{\"newAdminPin\":\"12\"}")]
    [InlineData("{\"newAdminPin\":\"12ab\"}")]
    [InlineData("{\"schedule\":\"todo el día\"}")]
    [InlineData("{\"schedule\":\"07:30-18:30/8\"}")]
    public void RejectsInvalidValues(string json)
    {
        Assert.Throws<FormatException>(() => TvConfig.FromJson(JsonNode.Parse(json)!.AsObject()));
    }

    [Fact]
    public void ScheduleGoesToTheTv()
    {
        var c = TvConfig.FromJson(JsonNode.Parse("{\"schedule\":\"07:30-18:30/12345\"}")!.AsObject());
        Assert.Equal("07:30-18:30/12345", (string?)c.ToJson()["schedule"]);
    }

    [Fact]
    public void EmptyPinRemovesIt()
    {
        Assert.Equal("", TvConfig.FromJson(JsonNode.Parse("{\"newAdminPin\":\"\"}")!.AsObject()).NewAdminPin);
    }

    [Fact]
    public void TargetAcceptsAnIp()
    {
        Assert.Equal("10.0.0.7", TvConfig.ResolveTarget(" 10.0.0.7 ", out var error));
        Assert.Null(error);
        Assert.Null(TvConfig.ResolveTarget("la tele", out error));
        Assert.NotNull(error);
    }
}
