using ProyectaPC.Services;
using Xunit;

public class InventoryTests
{
    [Fact]
    public void MarksOlderVersions()
    {
        var row = new InventoryRow("Sala 3", "10.0.0.5", "0.4.0", "Libre", "Siempre", 0, 0, 0, null, true);
        Assert.True(row.IsOutdated(new Version(0, 5, 0, 0)));
        Assert.False((row with { Version = "0.5.0" }).IsOutdated(new Version(0, 5, 0, 0)));
        Assert.False((row with { Version = "?" }).IsOutdated(new Version(0, 5, 0, 0)));
    }

    [Fact]
    public void Labels()
    {
        Assert.Equal("Siempre", Inventory.ScheduleLabel(""));
        Assert.Equal("07:30-18:30 L-V", Inventory.ScheduleLabel("07:30-18:30/12345"));
        Assert.Equal("08:00-13:00 S", Inventory.ScheduleLabel("08:00-13:00/6"));
        Assert.Equal("Sin respuesta", Inventory.StateLabel("idle", false));
        Assert.Equal("Mostrando un PC", Inventory.StateLabel("streaming", true));
    }

    [Fact]
    public void CsvQuotesWhatNeedsIt()
    {
        var csv = Inventory.ToCsv(new[]
        {
            new InventoryRow("Sala; 3", "10.0.0.5", "0.5.0", "Libre", "Siempre", 2, 45, 1, new DateTime(2026, 12, 1, 9, 5, 0), true),
        });
        Assert.Contains("\"Sala; 3\";10.0.0.5;0.5.0;Libre;Siempre;2;45;1;2026-12-01 09:05;?", csv);
    }

    [Theory]
    [InlineData(-1, "?")]
    [InlineData(1, "No")]
    [InlineData(2, "Posible")]
    [InlineData(16, "Posible")]
    public void SplitScreenNeedsTwoDecoders(int decoders, string label) =>
        Assert.Equal(label, Inventory.SplitLabel(decoders));
}
