using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace ProyectaPC.Services;

/// <summary>Describes the active network for the status bar.</summary>
public static class NetInfo
{
    /// <summary>True when the computer has a network with a gateway (Wi-Fi or cable).</summary>
    public static bool IsConnected() => Current().Ip != "-";

    public static (string Network, string Ip) Current()
    {
        try
        {
            var nic = NetworkInterface.GetAllNetworkInterfaces()
                .Where(n => n.OperationalStatus == OperationalStatus.Up
                            && n.NetworkInterfaceType != NetworkInterfaceType.Loopback
                            && n.NetworkInterfaceType != NetworkInterfaceType.Tunnel
                            && n.GetIPProperties().GatewayAddresses.Count > 0)
                .OrderBy(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ? 0 : 1)
                .FirstOrDefault();
            if (nic == null)
            {
                return ("Sin red", "-");
            }
            var ip = nic.GetIPProperties().UnicastAddresses
                .FirstOrDefault(a => a.Address.AddressFamily == AddressFamily.InterNetwork)?.Address.ToString() ?? "-";
            var kind = nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ? "Wi-Fi" : "Cable";
            // Windows names adapters "Wi-Fi" or "Ethernet" by default; only add the name when it says more
            var label = nic.Name.Equals(kind, StringComparison.OrdinalIgnoreCase)
                        || nic.Name.StartsWith("Ethernet", StringComparison.OrdinalIgnoreCase)
                ? kind : $"{kind} ({nic.Name})";
            return (label, ip);
        }
        catch (Exception)
        {
            return ("Desconocida", "-");
        }
    }
}
