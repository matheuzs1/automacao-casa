using System.Net;
using System.Text.Json;
using System.Text.Json.Nodes;
using GreeAC.Core.Crypto;
using GreeAC.Core.Model;

namespace GreeAC.Core.Protocol;

/// <summary>Identity of a device found on the LAN.</summary>
public sealed record DeviceInfo(string Mac, IPAddress Address, string Name, string? Firmware, string? Brand);

/// <summary>Credentials obtained by binding. Persist these to skip the bind step.</summary>
public sealed record DeviceBinding(string Key, CipherVersion Cipher);

/// <summary>Talks to one bound Gree unit. Requests are serialized: the module handles one at a time.</summary>
public sealed class GreeDevice(DeviceInfo info, DeviceBinding? binding = null) : IDisposable
{
    private static readonly TimeSpan RequestTimeout = TimeSpan.FromSeconds(2.5);
    private const int Attempts = 2;

    private readonly SemaphoreSlim _gate = new(1, 1);
    private IGreeCipher? _cipher = binding is null ? null : GreeCipher.Create(binding.Cipher, binding.Key);

    public DeviceInfo Info { get; private set; } = info;

    public DeviceBinding? Binding { get; private set; } = binding;

    public bool IsBound => _cipher is not null;

    private IPEndPoint Endpoint => new(Info.Address, GreeTransport.Port);

    /// <summary>Points the device at a new IP (after DHCP moved it) without losing the binding.</summary>
    public void UpdateAddress(IPAddress address) => Info = Info with { Address = address };

    /// <summary>
    /// Requests the device key. Tries the cipher the firmware most likely uses
    /// first and falls back to the other one.
    /// </summary>
    public async Task<DeviceBinding> BindAsync(CancellationToken cancellationToken = default)
    {
        var order = Binding?.Cipher == CipherVersion.V1 || IsOldFirmware(Info.Firmware)
            ? new[] { CipherVersion.V1, CipherVersion.V2 }
            : new[] { CipherVersion.V2, CipherVersion.V1 };

        Exception? last = null;
        foreach (var version in order)
        {
            var payload = new JsonObject
            {
                ["cid"] = Info.Mac,
                ["mac"] = Info.Mac,
                ["t"] = "bind",
                ["uid"] = 0,
            };

            try
            {
                var reply = await GreeTransport.RequestAsync(
                    Endpoint, Info.Mac, GreeCipher.Create(version), payload, 1, RequestTimeout, cancellationToken)
                    .ConfigureAwait(false);

                if (reply.Payload["t"]?.GetValue<string>() == "bindok" && reply.Payload["key"]?.GetValue<string>() is { Length: > 0 } key)
                {
                    Binding = new DeviceBinding(key, version);
                    _cipher = GreeCipher.Create(version, key);
                    return Binding;
                }

                last = new GreeProtocolException($"Unexpected bind reply: {reply.Payload.ToJsonString()}");
            }
            catch (GreeProtocolException ex)
            {
                last = ex;
            }
        }

        throw new GreeProtocolException("The air conditioner refused to bind.", last);
    }

    public async Task<AcState> GetStateAsync(AcState? previous = null, CancellationToken cancellationToken = default)
    {
        var payload = new JsonObject
        {
            ["cols"] = new JsonArray(GreeParam.StatusColumns.Select(c => (JsonNode)JsonValue.Create(c)!).ToArray()),
            ["mac"] = Info.Mac,
            ["t"] = "status",
        };

        var reply = await SendAsync(payload, cancellationToken).ConfigureAwait(false);
        if (reply["t"]?.GetValue<string>() != "dat")
        {
            throw new GreeProtocolException($"Unexpected status reply: {reply.ToJsonString()}");
        }

        var cols = reply["cols"]!.AsArray();
        var dat = reply["dat"]!.AsArray();
        var values = new Dictionary<string, int>();
        for (var i = 0; i < Math.Min(cols.Count, dat.Count); i++)
        {
            if (dat[i] is JsonValue value && value.GetValueKind() == JsonValueKind.Number)
            {
                values[cols[i]!.GetValue<string>()] = value.GetValue<int>();
            }
        }

        return AcState.FromValues(values, previous);
    }

    public async Task SetAsync(IReadOnlyDictionary<string, int> values, CancellationToken cancellationToken = default)
    {
        var payload = new JsonObject
        {
            ["opt"] = new JsonArray(values.Keys.Select(k => (JsonNode)JsonValue.Create(k)!).ToArray()),
            ["p"] = new JsonArray(values.Values.Select(v => (JsonNode)JsonValue.Create(v)!).ToArray()),
            ["t"] = "cmd",
        };

        var reply = await SendAsync(payload, cancellationToken).ConfigureAwait(false);
        var code = reply["r"]?.GetValue<int>() ?? 0;
        if (reply["t"]?.GetValue<string>() != "res" || code != 200)
        {
            throw new GreeProtocolException($"Command rejected (r={code}).");
        }
    }

    private async Task<JsonObject> SendAsync(JsonObject payload, CancellationToken cancellationToken)
    {
        if (_cipher is null)
        {
            await BindAsync(cancellationToken).ConfigureAwait(false);
        }

        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            GreeProtocolException? last = null;
            for (var attempt = 0; attempt < Attempts; attempt++)
            {
                try
                {
                    // Clone: a JsonNode can only be serialized while attached once.
                    var reply = await GreeTransport.RequestAsync(
                        Endpoint, Info.Mac, _cipher!, payload.DeepClone().AsObject(), 0, RequestTimeout, cancellationToken)
                        .ConfigureAwait(false);
                    return reply.Payload;
                }
                catch (GreeProtocolException ex)
                {
                    last = ex;
                }
            }

            throw last!;
        }
        finally
        {
            _gate.Release();
        }
    }

    /// <summary>Firmware V1.x uses ECB; V2+ (including "V3.4.M") uses GCM.</summary>
    private static bool IsOldFirmware(string? firmware)
    {
        if (string.IsNullOrEmpty(firmware))
        {
            return false;
        }

        var digits = firmware.TrimStart('V', 'v');
        return digits.Length > 0 && digits[0] == '1';
    }

    public void Dispose() => _gate.Dispose();
}
