using ProyectaPC.Services;
using Xunit;

public class TvMemoryTests
{
    private static readonly DateTime Now = new(2026, 12, 20, 10, 30, 0);

    [Fact]
    public void FollowsTvToNewAddressById()
    {
        var known = new List<KnownTv> { new() { Id = "tv-1", Name = "Sala 3", Address = "10.0.0.5", Paired = true } };
        var shown = TvMemory.Merge(known, new List<TvEntry> { new("Sala 3", "10.0.0.9", 47900, "tv-1", false) }, out var changed);
        Assert.True(changed);
        Assert.Equal("10.0.0.9", known[0].Address);
        var tv = Assert.Single(shown);
        Assert.True(tv.Paired);
        Assert.True(tv.Online);
    }

    [Fact]
    public void KeepsPairedAndManualTvsThatDidNotAnswer()
    {
        var known = new List<KnownTv>
        {
            new() { Id = "a", Name = "Emparejada", Address = "10.0.0.5", Paired = true },
            new() { Name = "10.0.0.6", Address = "10.0.0.6", Manual = true },
            new() { Id = "c", Name = "Vieja", Address = "10.0.0.7" },
        };
        var shown = TvMemory.Merge(known, new List<TvEntry>(), out var changed);
        Assert.False(changed);
        Assert.Equal(2, shown.Count);
        Assert.All(shown, t => Assert.False(t.Online));
    }

    [Fact]
    public void LastUsedComesFirstAndIsPreselected()
    {
        var known = new List<KnownTv>
        {
            new() { Id = "a", Name = "A", Address = "10.0.0.1", Paired = true, LastUsed = Now.AddDays(-2) },
            new() { Id = "b", Name = "B", Address = "10.0.0.2", Paired = true, LastUsed = Now },
        };
        var announced = new List<TvEntry>
        {
            new("A", "10.0.0.1", 47900, "a", false),
            new("B", "10.0.0.2", 47900, "b", false),
            new("C", "10.0.0.3", 47900, "c", false),
        };
        var shown = TvMemory.Merge(known, announced, out _);
        Assert.Equal(new[] { "B", "A", "C" }, shown.Select(t => t.Name));
        Assert.Equal("b", TvMemory.Preselect(shown)?.Id);
    }

    [Fact]
    public void NoPreselectionWhenLastTvIsOff()
    {
        var known = new List<KnownTv> { new() { Id = "a", Name = "A", Address = "10.0.0.1", Paired = true, LastUsed = Now } };
        Assert.Null(TvMemory.Preselect(TvMemory.Merge(known, new List<TvEntry>(), out _)));
    }

    [Fact]
    public void ManualTvGetsItsIdWhenItAnswers()
    {
        var known = new List<KnownTv> { new() { Name = "10.0.0.6", Address = "10.0.0.6", Manual = true } };
        TvMemory.Merge(known, new List<TvEntry> { new("Sala 5", "10.0.0.6", 47900, "tv-5", false) }, out var changed);
        Assert.True(changed);
        Assert.Equal("tv-5", known[0].Id);
        Assert.Equal("Sala 5", known[0].Name);
        Assert.True(known[0].Manual);
    }

    [Fact]
    public void RecordsCastAsPairedAndLastUsed()
    {
        var known = new List<KnownTv>();
        var k = TvMemory.RecordCast(known, new TvEntry("Sala 3", "10.0.0.5", 47900, null, false), "tv-1", "Sala 3", Now);
        Assert.Single(known);
        Assert.True(k.Paired);
        Assert.Equal(Now, k.LastUsed);
        Assert.Equal("tv-1", k.Id);
        // The same TV at another address is the same entry
        TvMemory.RecordCast(known, new TvEntry("Sala 3", "10.0.0.8", 47900, "tv-1", false), "tv-1", "Sala 3", Now);
        Assert.Single(known);
        Assert.Equal("10.0.0.8", known[0].Address);
    }

    [Fact]
    public void MissingAreKnownTvsWithIdNotAnnounced()
    {
        var known = new List<KnownTv>
        {
            new() { Id = "a", Address = "10.0.0.1", Paired = true },
            new() { Id = "b", Address = "10.0.0.2", Paired = true },
            new() { Address = "10.0.0.3", Manual = true },
        };
        var missing = TvMemory.Missing(known, new List<TvEntry> { new("A", "10.0.0.1", 47900, "a", false) });
        Assert.Equal("b", Assert.Single(missing).Id);
    }

    [Fact]
    public void MigratesOldManualList()
    {
        var settings = new AppSettings { ManualTvs = new List<string> { "10.0.0.6" } };
        TvMemory.Migrate(settings);
        Assert.Empty(settings.ManualTvs);
        var k = Assert.Single(settings.KnownTvs);
        Assert.True(k.Manual);
        Assert.Equal("10.0.0.6", k.Address);
    }

    [Fact]
    public void WritesFriendlyDates()
    {
        Assert.Equal("hoy 09:15", TvMemory.When(new DateTime(2026, 12, 20, 9, 15, 0), Now));
        Assert.Equal("ayer 18:00", TvMemory.When(new DateTime(2026, 12, 19, 18, 0, 0), Now));
        Assert.Equal("02/11/2026", TvMemory.When(new DateTime(2026, 11, 2, 8, 0, 0), Now));
    }

    [Fact]
    public void SubnetHostsSkipThisComputer()
    {
        var hosts = TvLocator.SubnetHosts("192.168.1.50");
        Assert.Equal(253, hosts.Count);
        Assert.DoesNotContain("192.168.1.50", hosts);
        Assert.Contains("192.168.1.1", hosts);
        Assert.Contains("192.168.1.254", hosts);
        Assert.Empty(TvLocator.SubnetHosts(null));
        Assert.Empty(TvLocator.SubnetHosts("fe80::1"));
    }
}
