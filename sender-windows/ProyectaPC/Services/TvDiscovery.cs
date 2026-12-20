using Zeroconf;

namespace ProyectaPC.Services;

public sealed record TvEntry(string Name, string Address, int Port, string? Id, bool Manual);

/// <summary>Finds Proyecta TV receivers announced over mDNS as _proyecta._tcp.</summary>
public static class TvDiscovery
{
    public const string ServiceType = "_proyecta._tcp.local.";

    public static async Task<List<TvEntry>> ScanAsync(TimeSpan duration, CancellationToken ct = default)
    {
        var result = new List<TvEntry>();
        try
        {
            var hosts = await ZeroconfResolver.ResolveAsync(ServiceType, duration, cancellationToken: ct);
            foreach (var host in hosts)
            {
                foreach (var service in host.Services.Values)
                {
                    string? id = null;
                    foreach (var props in service.Properties)
                    {
                        if (props.TryGetValue("id", out var v))
                        {
                            id = v;
                        }
                    }
                    var address = host.IPAddresses.FirstOrDefault(a => a.Contains('.')) ?? host.IPAddress;
                    result.Add(new TvEntry(host.DisplayName, address, service.Port, id, false));
                }
            }
        }
        catch (Exception)
        {
            // mDNS can be blocked by the network or firewall; manual TVs still work.
        }
        return result;
    }
}
