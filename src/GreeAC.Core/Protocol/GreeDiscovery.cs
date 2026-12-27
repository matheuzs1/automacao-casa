using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;
using GreeAC.Core.Crypto;

namespace GreeAC.Core.Protocol;

/// <summary>Finds Gree units on the local network.</summary>
public static class GreeDiscovery
{
    private static readonly byte[] ScanMessage = Encoding.ASCII.GetBytes("{\"t\":\"scan\"}");

    /// <summary>
    /// Broadcasts a scan on every IPv4 interface and also sweeps each small
    /// subnet host by host. The unicast sweep matters when the router or the
    /// Windows firewall drops replies to broadcasts.
    /// </summary>
    public static async Task<IReadOnlyList<DeviceInfo>> ScanAsync(TimeSpan duration, CancellationToken cancellationToken = default)
    {
        using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
        GreeTransport.IgnoreConnectionReset(udp);

        var found = new Dictionary<string, DeviceInfo>(StringComparer.OrdinalIgnoreCase);
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        cts.CancelAfter(duration);

        var receive = ReceiveLoopAsync(udp, found, cts.Token);
        await SendScansAsync(udp, cts.Token).ConfigureAwait(false);

        try
        {
            await receive.ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
        }

        return found.Values.ToList();
    }

    /// <summary>Asks a single host whether it is a Gree unit.</summary>
    public static async Task<DeviceInfo?> ProbeAsync(IPAddress address, TimeSpan timeout, CancellationToken cancellationToken = default)
    {
        using var udp = new UdpClient(AddressFamily.InterNetwork);
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
        GreeTransport.IgnoreConnectionReset(udp);
        await udp.SendAsync(ScanMessage, new IPEndPoint(address, GreeTransport.Port), cancellationToken).ConfigureAwait(false);

        using var cts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        cts.CancelAfter(timeout);
        try
        {
            while (true)
            {
                var result = await udp.ReceiveAsync(cts.Token).ConfigureAwait(false);
                if (TryParse(result, out var info))
                {
                    return info;
                }
            }
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            return null;
        }
    }

    private static async Task SendScansAsync(UdpClient udp, CancellationToken token)
    {
        var targets = new List<IPAddress> { IPAddress.Broadcast };
        var sweep = new List<IPAddress>();

        foreach (var (address, mask) in LocalSubnets())
        {
            var a = BitConverter.ToUInt32(address.GetAddressBytes().Reverse().ToArray());
            var m = BitConverter.ToUInt32(mask.GetAddressBytes().Reverse().ToArray());
            var network = a & m;
            var broadcast = network | ~m;
            targets.Add(ToAddress(broadcast));

            // Sweep only small subnets (/22 or smaller) to stay polite.
            if (broadcast - network <= 1024)
            {
                for (var host = network + 1; host < broadcast; host++)
                {
                    if (host != a)
                    {
                        sweep.Add(ToAddress(host));
                    }
                }
            }
        }

        foreach (var target in targets.Distinct())
        {
            await TrySendAsync(udp, target, token).ConfigureAwait(false);
        }

        foreach (var target in sweep)
        {
            await TrySendAsync(udp, target, token).ConfigureAwait(false);
        }
    }

    private static async Task TrySendAsync(UdpClient udp, IPAddress target, CancellationToken token)
    {
        try
        {
            await udp.SendAsync(ScanMessage, new IPEndPoint(target, GreeTransport.Port), token).ConfigureAwait(false);
        }
        catch (SocketException)
        {
            // Unreachable network or interface down: skip this target.
        }
    }

    private static async Task ReceiveLoopAsync(UdpClient udp, Dictionary<string, DeviceInfo> found, CancellationToken token)
    {
        while (true)
        {
            UdpReceiveResult result;
            try
            {
                result = await udp.ReceiveAsync(token).ConfigureAwait(false);
            }
            catch (SocketException)
            {
                // ICMP port-unreachable from a swept host surfaces as a reset; ignore it.
                continue;
            }

            if (TryParse(result, out var info))
            {
                lock (found)
                {
                    found[info.Mac] = info;
                }
            }
        }
    }

    private static bool TryParse(UdpReceiveResult result, out DeviceInfo info)
    {
        info = null!;
        try
        {
            var outer = JsonNode.Parse(result.Buffer)?.AsObject();
            if (outer is null || outer["t"]?.GetValue<string>() != "pack")
            {
                return false;
            }

            var version = outer.ContainsKey("tag") ? CipherVersion.V2 : CipherVersion.V1;
            var pack = GreeTransport.OpenEnvelope(outer, GreeCipher.Create(version));
            if (pack["t"]?.GetValue<string>() != "dev")
            {
                return false;
            }

            var mac = pack["mac"]?.GetValue<string>() ?? outer["cid"]?.GetValue<string>();
            if (string.IsNullOrEmpty(mac))
            {
                return false;
            }

            info = new DeviceInfo(
                mac,
                result.RemoteEndPoint.Address,
                pack["name"]?.GetValue<string>() is { Length: > 0 } name ? name : mac,
                pack["ver"]?.GetValue<string>(),
                pack["brand"]?.GetValue<string>());
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    private static IEnumerable<(IPAddress Address, IPAddress Mask)> LocalSubnets()
    {
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up || nic.NetworkInterfaceType == NetworkInterfaceType.Loopback)
            {
                continue;
            }

            // Skip virtual adapters (Hyper-V, VPN tunnels) that never host the AC.
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Tunnel || nic.Description.Contains("Hyper-V", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            foreach (var unicast in nic.GetIPProperties().UnicastAddresses)
            {
                if (unicast.Address.AddressFamily == AddressFamily.InterNetwork
                    && unicast.IPv4Mask is { } mask
                    && !unicast.Address.ToString().StartsWith("169.254.", StringComparison.Ordinal))
                {
                    yield return (unicast.Address, mask);
                }
            }
        }
    }

    private static IPAddress ToAddress(uint value) => new(BitConverter.GetBytes(value).Reverse().ToArray());
}
