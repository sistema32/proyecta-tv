using ProyectaPC.Services;
using Xunit;

public class ShowFilesTests
{
    [Fact]
    public void KeepsSupportedFilesInOrder()
    {
        var sizes = new Dictionary<string, long>
        {
            [@"C:\clase\b.pdf"] = 1000, [@"C:\clase\a.JPG"] = 2000, [@"C:\clase\notas.docx"] = 10,
            [@"C:\clase\vacio.png"] = 0, [@"C:\clase\peli.mp4"] = ShowFiles.MaxFileBytes + 1,
        };
        var files = ShowFiles.Check(sizes.Keys, p => sizes[p], out var error);
        Assert.Equal(new[] { @"C:\clase\b.pdf", @"C:\clase\a.JPG" }, files.Select(f => f.Path));
        Assert.NotNull(error);
        Assert.Contains("notas.docx", error);
        Assert.Contains("vacio.png", error);
        Assert.Contains("peli.mp4", error);
    }

    [Fact]
    public void AllGoodMeansNoError()
    {
        var files = ShowFiles.Check(new[] { "a.png", "b.webm", "a.png" }, _ => 5, out var error);
        Assert.Equal(2, files.Count);
        Assert.Null(error);
    }

    [Fact]
    public void LimitsCountAndTotal()
    {
        var many = Enumerable.Range(0, ShowFiles.MaxFiles + 3).Select(i => $"f{i}.png");
        Assert.Equal(ShowFiles.MaxFiles, ShowFiles.Check(many, _ => 1, out var error).Count);
        Assert.NotNull(error);
        var big = Enumerable.Range(0, 4).Select(i => $"v{i}.mp4");
        Assert.Equal(3, ShowFiles.Check(big, _ => 150L * 1024 * 1024, out _).Count);
    }

    [Theory]
    [InlineData(500, "1 KB")]
    [InlineData(2 * 1024 * 1024 + 400 * 1024, "2,4 MB")]
    public void FriendlySizes(long bytes, string expected)
    {
        var old = Thread.CurrentThread.CurrentCulture;
        Thread.CurrentThread.CurrentCulture = new System.Globalization.CultureInfo("es-CL");
        try
        {
            Assert.Equal(expected, ShowFiles.Size(bytes));
        }
        finally
        {
            Thread.CurrentThread.CurrentCulture = old;
        }
    }

    [Fact]
    public void FilterListsEveryKind()
    {
        Assert.Contains("*.pdf", ShowFiles.DialogFilter);
        Assert.Contains("*.jpg", ShowFiles.DialogFilter);
        Assert.Contains("*.mp4", ShowFiles.DialogFilter);
    }
}
