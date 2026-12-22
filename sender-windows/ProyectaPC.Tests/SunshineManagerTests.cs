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

public class SunshineClientsTests
{
    private const string List = """
        {"named_certs":[
          {"name":"Sala 3 (5c59f0)","uuid":"u1","enabled":true},
          {"name":"Sala 4","uuid":"u2","enabled":true},
          {"name":"Sala 3 (5c59f0)","uuid":"u3","enabled":true},
          {"name":"Sala 5","uuid":"u4"},{"name":"Sala 5","uuid":"u5"}
        ],"status":true}
        """;

    [Fact]
    public void PairingNameAddsTheId()
    {
        Assert.Equal("Sala 3 (5c59f0)", SunshineManager.PairingName(" Sala 3 ", "5c59f060-6a36"));
        Assert.Equal("Proyecta TV", SunshineManager.PairingName("", null));
        Assert.Equal(100, SunshineManager.PairingName(new string('x', 120), "abcdef").Length);
    }

    [Fact]
    public void FindsTheTvsEntries()
    {
        var clients = SunshineManager.ParseClients(List);
        Assert.Equal(5, clients.Count);
        Assert.Equal(new[] { "u1", "u3" }, SunshineManager.ClientsOf(clients, "Sala 3 (5c59f0)", "Sala 3"));
        // Paired before ids were added to the name: only when the plain name is unique
        Assert.Equal(new[] { "u2" }, SunshineManager.ClientsOf(clients, "Sala 4 (aaaaaa)", "Sala 4"));
        Assert.Empty(SunshineManager.ClientsOf(clients, null, "Sala 5"));
        Assert.Empty(SunshineManager.ClientsOf(clients, null, "Otra"));
    }

    [Fact]
    public void KeepsOnlyTheNewestPairing()
    {
        var clients = SunshineManager.ParseClients(List);
        Assert.Equal(new[] { "u1" }, SunshineManager.OlderDuplicates(clients, "Sala 3 (5c59f0)"));
        Assert.Empty(SunshineManager.OlderDuplicates(clients, "Sala 4"));
    }

    [Fact]
    public void BadListIsEmpty()
    {
        Assert.Empty(SunshineManager.ParseClients("not json"));
    }

    [Fact]
    public void PicksTheInstallerForThisProcessor()
    {
        var current = new[]
        {
            "Sunshine-Windows-AMD64-debuginfo.7z", "Sunshine-Windows-AMD64-installer.msi",
            "Sunshine-Windows-AMD64-lite.zip", "Sunshine-Windows-ARM64-installer.msi", "sunshine.rb",
        };
        Assert.Equal("Sunshine-Windows-AMD64-installer.msi", SunshineManager.PickInstaller(current, arm64: false));
        Assert.Equal("Sunshine-Windows-ARM64-installer.msi", SunshineManager.PickInstaller(current, arm64: true));

        var old = new[] { "sunshine-windows-installer.exe", "sunshine-windows-portable.zip" };
        Assert.Equal("sunshine-windows-installer.exe", SunshineManager.PickInstaller(old, arm64: false));
        Assert.Equal("sunshine-windows-installer.exe", SunshineManager.PickInstaller(old, arm64: true));

        Assert.Null(SunshineManager.PickInstaller(new[] { "sunshine.AppImage" }, arm64: false));
    }

    [Fact]
    public void TestedReleaseMatchesTheInstallerLock()
    {
        var dir = AppContext.BaseDirectory;
        while (dir != null && !File.Exists(Path.Combine(dir, "installer", "sunshine.lock")))
        {
            dir = Path.GetDirectoryName(dir);
        }
        Assert.NotNull(dir);
        var lockText = File.ReadAllText(Path.Combine(dir!, "installer", "sunshine.lock"));
        Assert.Contains("tag=" + SunshineManager.TestedVersion + "\n", lockText.Replace("\r", ""));
        Assert.Contains("file=" + SunshineManager.TestedInstaller(arm64: false) + "\n", lockText.Replace("\r", ""));
        Assert.EndsWith(SunshineManager.TestedVersion + "/Sunshine-Windows-AMD64-installer.msi",
            SunshineManager.TestedInstallerUrl(arm64: false));
    }

    [Fact]
    public void FindsTheVirtualMonitorEvenWhenOff()
    {
        const string log = """
            [2026-12-21 10:00:00]: Info: Currently available display devices:
            [
              {"device_id":"{AAA}","display_name":"\\\\.\\DISPLAY1","friendly_name":"ROG PG279Q",
               "info":{"primary":true,"resolution":{"width":2560,"height":1440}}},
              {"device_id":"{VVV}","display_name":"","friendly_name":"VDD by MTT","info":null}
            ]
            """;
        Assert.Equal("{VVV}", SunshineManager.VirtualDisplayId(log));
        // Only active screens are offered as "the screen shown"
        Assert.Single(SunshineManager.ParseDisplays(log));
        Assert.Null(SunshineManager.VirtualDisplayId("[2026-12-21]: Info: nothing"));
    }

    [Fact]
    public void RecognisesTheVirtualMonitorDriver()
    {
        Assert.True(VirtualDisplay.HasHardwareId("Root\\MttVDD\0\0"));
        Assert.True(VirtualDisplay.HasHardwareId("SomethingElse\0root\\mttvdd\0"));
        Assert.False(VirtualDisplay.HasHardwareId("Root\\MttVDD2\0PCI\\VEN_10DE\0"));
    }
}

public class SoloWindowTests
{
    [Fact]
    public void ReadsWhereTheVirtualMonitorIs()
    {
        // 1920×1080 to the right of a 2560-wide screen, one row down: x = 2560, y = -120
        ulong u0 = 1920UL | (1080UL << 32);
        ulong u1 = 21UL | ((ulong)(uint)2560 << 32);
        ulong u2 = (uint)unchecked((uint)-120);
        Assert.Equal((2560, -120, 1920, 1080), ProyectaPC.Services.VirtualDisplay.SourceRect(u0, u1, u2));
    }

    [Fact]
    public void KnowsWhetherAWindowIsOnTheTv()
    {
        var tv = (2560, 0, 1920, 1080);
        Assert.True(ProyectaPC.Services.WindowMover.Contains(tv, 3000, 500));
        Assert.False(ProyectaPC.Services.WindowMover.Contains(tv, 1200, 500));
    }
}

public class SecondScreenTests
{
    [Fact]
    public void ShowsTheOtherScreen()
    {
        // Main shows the real screen: the second shows the virtual one (Proyecta switches it on)
        Assert.Equal(("{VVV}", false, (string?)null), ProyectaPC.Services.SecondScreen.ChooseContent(false, "{VVV}"));
        // Main extends: not offered (both would switch the virtual monitor)
        Assert.NotNull(ProyectaPC.Services.SecondScreen.ChooseContent(true, "{VVV}").Problem);
        // No virtual monitor: say what to install
        Assert.NotNull(ProyectaPC.Services.SecondScreen.ChooseContent(false, null).Problem);
    }

    [Fact]
    public void UsesItsOwnPortAndFiles()
    {
        var conf = ProyectaPC.Services.SecondScreen.Config(@"C:\Users\p\AppData\Local\Proyecta\tv2", "{VVV}", false, "SALA3");
        Assert.Contains("port = 47889", conf);
        Assert.Contains("sunshine_name = SALA3 (2)", conf);
        Assert.Contains("output_name = {VVV}", conf);
        Assert.Contains("dd_configuration_option = disabled", conf);
        Assert.Contains("keyboard = disabled", conf);
        Assert.Contains(@"tv2", conf.Split('\n').Single(l => l.StartsWith("file_state")));
        // None of the second one's ports (base −5 … base +21) touches the main one's (47984 … 48010)
        Assert.True(47889 + 21 < 47984);
    }
}

public class MotorTests
{
    [Fact]
    public void KeepsChoicesAndAlwaysUsesItsPort()
    {
        var defaults = new Dictionary<string, string> { ["port"] = "47789", ["keyboard"] = "disabled", ["sunshine_name"] = "PC" };
        // A screen and remote input someone chose stay; the port is always the motor's
        var settings = ProyectaPC.Services.SunshineManager.MotorSettings("keyboard = enabled\nport = 47989\n# mouse = x\n", defaults);
        Assert.Equal("47789", settings["port"]);
        Assert.False(settings.ContainsKey("keyboard"));
        Assert.Equal("PC", settings["sunshine_name"]);
        Assert.Equal(3, ProyectaPC.Services.SunshineManager.MotorSettings("", defaults).Count);
    }
}
