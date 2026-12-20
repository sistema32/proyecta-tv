using System.Net;
using System.Text.Json;
using ProyectaPC.Services;
using Xunit;

public class SunshineManagerTests
{
    [Fact]
    public void ParsesActiveDisplays()
    {
        const string log = """
            [2026-12-01 10:00:00]: Info: Currently available display devices:
            [
              {"device_id":"{AAA}","display_name":"\\\\.\\DISPLAY1","friendly_name":"ROG [PG279Q]",
               "info":{"primary":true,"resolution":{"width":2560,"height":1440}}},
              {"device_id":"{BBB}","display_name":"","friendly_name":"Apagada","info":null}
            ]
            [2026-12-01 10:00:01]: Info: next line
            """;
        var displays = SunshineManager.ParseDisplays(log);
        var d = Assert.Single(displays);
        Assert.Equal("{AAA}", d.DeviceId);
        Assert.Contains("ROG [PG279Q]", d.Label);
        Assert.Contains("2560×1440", d.Label);
        Assert.Contains("principal", d.Label);
    }

    [Fact]
    public void NoDisplaysWithoutMarker()
    {
        Assert.Empty(SunshineManager.ParseDisplays("nothing here"));
    }

    [Fact]
    public void UpdatesConfigKeepingOtherLines()
    {
        var path = Path.GetTempFileName();
        try
        {
            File.WriteAllLines(path, new[] { "# comment = keep", "port = 47989", "origin_web_ui_allowed = pc" });
            SunshineManager.UpdateConfig(path, new Dictionary<string, string>
            {
                ["origin_web_ui_allowed"] = "lan", ["output_name"] = "{AAA}",
            });
            var lines = File.ReadAllLines(path);
            Assert.Contains("# comment = keep", lines);
            Assert.Contains("port = 47989", lines);
            Assert.Contains("origin_web_ui_allowed = lan", lines);
            Assert.Contains("output_name = {AAA}", lines);
            Assert.Equal(4, lines.Length);
        }
        finally
        {
            File.Delete(path);
        }
    }

    [Theory]
    [InlineData(HttpStatusCode.NotFound, true)]
    [InlineData(HttpStatusCode.MethodNotAllowed, true)]
    [InlineData(HttpStatusCode.Unauthorized, false)]
    [InlineData(HttpStatusCode.OK, false)]
    public void DetectsOldPinApi(HttpStatusCode status, bool legacy)
    {
        Assert.Equal(legacy, SunshineManager.IsLegacyPinApi(status));
    }

    [Fact]
    public void PinRequestShapeDependsOnVersion()
    {
        var current = JsonSerializer.Serialize(SunshineManager.BuildPinRequest(
            new SunshineManager.PendingPairing { Id = "abc" }, "1234", "TV"));
        Assert.Equal("{\"pairing_id\":\"abc\",\"pin\":\"1234\",\"name\":\"TV\"}", current);
        var legacy = JsonSerializer.Serialize(SunshineManager.BuildPinRequest(
            new SunshineManager.PendingPairing(), "1234", "TV"));
        Assert.Equal("{\"pin\":\"1234\",\"name\":\"TV\"}", legacy);
    }

    [Theory]
    [InlineData("v2026.1216.54335", "2026.1216.54335")]
    [InlineData("2026.1216.54335+abc", "2026.1216.54335")]
    [InlineData(" V2026.906.1-beta ", "2026.906.1")]
    public void NormalizesVersions(string raw, string expected)
    {
        Assert.Equal(expected, SunshineManager.NormalizeVersion(raw));
    }

    [Fact]
    public void KnowsTheTestedVersion()
    {
        Assert.True(SunshineManager.IsTestedVersion(SunshineManager.TestedVersion.TrimStart('v')));
        Assert.False(SunshineManager.IsTestedVersion("2025.924.1"));
        Assert.False(SunshineManager.IsTestedVersion(null));
    }
}
