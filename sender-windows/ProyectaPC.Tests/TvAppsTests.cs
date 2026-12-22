using ProyectaPC.Services;
using Xunit;

public class TvAppsTests
{
    [Fact]
    public void KeepsOnlyValidEntries()
    {
        var apps = TvApps.Parse("""
            [
              {"name":" GeoGebra ","target":"C:\\Program Files\\GeoGebra\\GeoGebra.exe"},
              {"name":"Clase","target":"https://www.example.org/clase"},
              {"name":"geogebra","target":"C:\\otro.exe"},
              {"name":"","target":"C:\\x.exe"},
              {"name":"Relativa","target":"programa.exe"},
              {"name":"Sin destino","target":""}
            ]
            """);
        Assert.Equal(new[] { "GeoGebra", "Clase" }, apps.Select(a => a.Name));
        Assert.Empty(TvApps.Parse("not json"));
    }

    [Fact]
    public void ExplainsWhatIsWrong()
    {
        Assert.Null(TvApps.Check(new TvApp("PowerPoint", @"C:\clase.pptx")));
        Assert.NotNull(TvApps.Check(new TvApp(new string('a', 61), @"C:\x.exe")));
        Assert.NotNull(TvApps.Check(new TvApp("Web", "ftp://servidor/archivo")));
        Assert.NotNull(TvApps.Check(new TvApp("Linea\nnueva", @"C:\x.exe")));
    }

    [Fact]
    public void OnlyOpensWhatIsOnTheList()
    {
        Assert.False(TvApps.Open(new[] { new TvApp("GeoGebra", @"C:\geogebra.exe") }, "calc"));
    }
}
