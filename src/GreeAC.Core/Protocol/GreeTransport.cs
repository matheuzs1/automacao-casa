using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using GreeAC.Core.Crypto;

namespace GreeAC.Core.Protocol;

/// <summary>Raised when the device does not answer or answers with an error.</summary>
public sealed class GreeProtocolException(string message, Exception? inner = null) : Exception(message, inner);

/// <summary>Decrypted reply from the device.</summary>
public sealed record GreeReply(JsonObject Outer, JsonObject Payload);

/// <summary>Builds, sends and decrypts Gree "pack" envelopes over UDP port 7000.</summary>
public static class GreeTransport
{
    public const int Port = 7000;

    private static readonly JsonSerializerOptions Compact = new() { WriteIndented = false };

    /// <summary>
    /// On Windows an ICMP "port unreachable" makes the next UDP receive throw
    /// ConnectionReset. Turn that off so one dead host cannot abort a receive loop.
    /// </summary>
    public static void IgnoreConnectionReset(UdpClient udp)
    {
        if (OperatingSystem.IsWindows())
        {
            const int SIO_UDP_CONNRESET = -1744830452;
            udp.Client.IOControl(SIO_UDP_CONNRESET, [0, 0, 0, 0], null);
        }
    }

    /// <summary>Wraps an encrypted payload in the outer envelope the device expects.</summary>
    public static string BuildEnvelope(string mac, IGreeCipher cipher, JsonObject payload, int i = 0)
    {
        var (pack, tag) = cipher.Encrypt(payload.ToJsonString(Compact));
        var outer = new JsonObject
        {
            ["cid"] = "app",
            ["i"] = i,
            ["t"] = "pack",
            ["uid"] = 0,
            ["tcid"] = mac,
            ["pack"] = pack,
        };

        if (tag is not null)
        {
            outer["tag"] = tag;
        }

        return outer.ToJsonString(Compact);
    }

    /// <summary>Decrypts the <c>pack</c> of an outer envelope.</summary>
    public static JsonObject OpenEnvelope(JsonObject outer, IGreeCipher cipher)
    {
        var pack = outer["pack"]?.GetValue<string>() ?? throw new GreeProtocolException("Reply has no pack.");
        var tag = outer["tag"]?.GetValue<string>();
        var json = cipher.Decrypt(pack, tag);
        return JsonNode.Parse(json)?.AsObject() ?? throw new GreeProtocolException("Reply pack is empty.");
    }

    /// <summary>Sends one encrypted request and waits for the matching reply.</summary>
    public static async Task<GreeReply> RequestAsync(
        IPEndPoint endpoint,
        string mac,
        IGreeCipher cipher,
        JsonObject payload,
        int i,
        TimeSpan timeout,
        CancellationToken cancellationToken)
    {
        var message = Encoding.UTF8.GetBytes(BuildEnvelope(mac, cipher, payload, i));

        using var udp = new UdpClient(AddressFamily.InterNetwork);
        udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
        IgnoreConnectionReset(udp);
        await udp.SendAsync(message, endpoint, cancellationToken).ConfigureAwait(false);

        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeoutCts.CancelAfter(timeout);

        while (true)
        {
            UdpReceiveResult result;
            try
            {
                result = await udp.ReceiveAsync(timeoutCts.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
            {
                throw new GreeProtocolException($"No reply from {endpoint} within {timeout.TotalSeconds:0.#} s.");
            }

            if (!result.RemoteEndPoint.Address.Equals(endpoint.Address))
            {
                continue;
            }

            var outer = JsonNode.Parse(result.Buffer)?.AsObject();
            if (outer is null || outer["t"]?.GetValue<string>() != "pack")
            {
                continue;
            }

            try
            {
                return new GreeReply(outer, OpenEnvelope(outer, cipher));
            }
            catch (Exception ex) when (ex is System.Security.Cryptography.CryptographicException or JsonException)
            {
                throw new GreeProtocolException("Could not decrypt the reply (wrong key or cipher).", ex);
            }
        }
    }
}
