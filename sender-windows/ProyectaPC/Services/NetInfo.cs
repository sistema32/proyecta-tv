using System.Management;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace ProyectaPC.Services;

public enum NetworkCategory { Unknown, Public, Private, Domain }

/// <summary>The network this computer uses to reach the TVs.</summary>
public sealed record NetworkState(
    bool Connected, bool Wireless, string Name, string Ip, int InterfaceIndex, NetworkCategory Category)
{
    /// <summary>"Wi-Fi «Colegio»", "Cable «Red»", "Sin red"…</summary>
    public string Label => !Connected ? "Sin red"
        : string.IsNullOrEmpty(Name) ? (Wireless ? "Wi-Fi" : "Cable")
        : $"{(Wireless ? "Wi-Fi" : "Cable")} «{Name}»";
}

public static class NetInfo
{
    /// <summary>True when the computer has a network with a gateway (Wi-Fi or cable).</summary>
    public static bool IsConnected() => FindInterface() != null;

    public static NetworkState Current()
    {
        try
        {
            var nic = FindInterface();
            if (nic == null)
            {
                return new NetworkState(false, false, "", "-", -1, NetworkCategory.Unknown);
            }
            var props = nic.GetIPProperties();
            var ip = props.UnicastAddresses
                .FirstOrDefault(a => a.Address.AddressFamily == AddressFamily.InterNetwork)?.Address.ToString() ?? "-";
            var index = -1;
            try
            {
                index = props.GetIPv4Properties()?.Index ?? -1;
            }
            catch (NetworkInformationException)
            {
                // No IPv4 on this adapter
            }
            var (name, category) = ReadProfile(index);
            return new NetworkState(true, nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211,
                name, ip, index, category);
        }
        catch (Exception)
        {
            return new NetworkState(false, false, "", "-", -1, NetworkCategory.Unknown);
        }
    }

    private static NetworkInterface? FindInterface() =>
        NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up
                        && n.NetworkInterfaceType != NetworkInterfaceType.Loopback
                        && n.NetworkInterfaceType != NetworkInterfaceType.Tunnel
                        && n.GetIPProperties().GatewayAddresses.Count > 0
                        && n.GetIPProperties().UnicastAddresses.Any(a => a.Address.AddressFamily == AddressFamily.InterNetwork))
            .OrderBy(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ? 0 : 1)
            .FirstOrDefault();

    /// <summary>
    /// Reads Windows' network profile for the adapter: its name (for Wi-Fi, normally the
    /// network's SSID) and whether Windows treats it as public or private. A public network
    /// blocks discovery of the TVs.
    /// </summary>
    private static (string Name, NetworkCategory Category) ReadProfile(int interfaceIndex)
    {
        if (interfaceIndex < 0 || !OperatingSystem.IsWindows())
        {
            return ("", NetworkCategory.Unknown);
        }
        try
        {
            using var searcher = new ManagementObjectSearcher(@"root\StandardCimv2",
                $"SELECT Name, NetworkCategory FROM MSFT_NetConnectionProfile WHERE InterfaceIndex = {interfaceIndex}");
            foreach (var o in searcher.Get())
            {
                var name = o["Name"] as string ?? "";
                var category = Convert.ToInt32(o["NetworkCategory"]) switch
                {
                    0 => NetworkCategory.Public,
                    1 => NetworkCategory.Private,
                    2 => NetworkCategory.Domain,
                    _ => NetworkCategory.Unknown,
                };
                return (name, category);
            }
        }
        catch (Exception)
        {
            // WMI unavailable: show the network without its name
        }
        return ("", NetworkCategory.Unknown);
    }
}
