using System.Net.Http;
using System.Net;
using System.Net.Sockets;

namespace ProyectaPC.Services;

/// <summary>
/// Finds known TVs that changed address (the router gave them a new IP) when mDNS does not announce
/// them: asks their last address first, then every address of this computer's /24 network.
/// </summary>
public static class TvLocator
{
    /// <summary>Addresses of the /24 network of <paramref name="ownIp"/>, without the computer itself.</summary>
    public static List<string> SubnetHosts(string? ownIp)
    {
        var result = new List<string>();
        if (ownIp == null || !IPAddress.TryParse(ownIp, out var ip) || ip.AddressFamily != AddressFamily.InterNetwork)
        {
            return result;
        }
        var b = ip.GetAddressBytes();
        for (var i = 1; i < 255; i++)
        {
            if (i != b[3])
            {
                result.Add($"{b[0]}.{b[1]}.{b[2]}.{i}");
            }
        }
        return result;
    }

    /// <summary>Returns the TVs found, by id: (address, name).</summary>
    public static async Task<Dictionary<string, (string Address, string Name)>> FindAsync(
        IReadOnlyCollection<KnownTv> missing, string? ownIp, CancellationToken ct = default)
    {
        var found = new Dictionary<string, (string, string)>();
        var wanted = missing.Where(k => !string.IsNullOrEmpty(k.Id)).Select(k => k.Id).ToHashSet();
        if (wanted.Count == 0)
        {
            return found;
        }

        // Most of the time the TV is still where it was
        var candidates = missing.Select(k => k.Address).Distinct().ToList();
        await ProbeAllAsync(candidates, wanted, found, ct);
        if (found.Count == wanted.Count)
        {
            return found;
        }
        var rest = SubnetHosts(ownIp).Except(candidates).ToList();
        await ProbeAllAsync(rest, wanted, found, ct);
        return found;
    }

    private static async Task ProbeAllAsync(List<string> hosts, HashSet<string> wanted,
        Dictionary<string, (string, string)> found, CancellationToken ct)
    {
        using var gate = new SemaphoreSlim(64);
        var tasks = hosts.Select(async host =>
        {
            await gate.WaitAsync(ct);
            try
            {
                if (!await IsOpenAsync(host, ReceiverClient.DefaultPort, ct))
                {
                    return;
                }
                var info = await new ReceiverClient(host).GetInfoAsync(ct);
                if (info != null && wanted.Contains(info.Id))
                {
                    lock (found)
                    {
                        found[info.Id] = (host, info.Name);
                    }
                }
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or SocketException
                                           or System.Text.Json.JsonException)
            {
                // Not a Proyecta TV, or it did not answer
            }
            finally
            {
                gate.Release();
            }
        });
        await Task.WhenAll(tasks);
    }

    private static async Task<bool> IsOpenAsync(string host, int port, CancellationToken ct)
    {
        using var client = new TcpClient();
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromMilliseconds(400));
        try
        {
            await client.ConnectAsync(host, port, timeout.Token);
            return true;
        }
        catch (Exception ex) when (ex is SocketException or OperationCanceledException)
        {
            return false;
        }
    }
}
