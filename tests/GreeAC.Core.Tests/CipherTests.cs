using System.Text.Json.Nodes;
using GreeAC.Core.Crypto;
using GreeAC.Core.Protocol;

namespace GreeAC.Core.Tests;

/// <summary>Vectors produced with pycryptodome and a scan reply with the shape of a real unit's (firmware V3.4.M), using a made-up MAC.</summary>
public class CipherTests
{
    private const string BindPayload = "{\"mac\":\"aabbccddeeff\",\"t\":\"bind\",\"uid\":0}";

    [Fact]
    public void V2_encrypt_matches_reference_implementation()
    {
        var (pack, tag) = GreeCipher.Create(CipherVersion.V2).Encrypt(BindPayload);

        Assert.Equal("JtoT1XUt89Ky557VOSoRU8ok7oUAzgWyIl52X7OFwurdNHgGiUNkepU=", pack);
        Assert.Equal("7OLw15QmZQQLFkRgI9whIA==", tag);
    }

    [Fact]
    public void V2_round_trips()
    {
        var cipher = GreeCipher.Create(CipherVersion.V2, "0123456789abcdef");
        var (pack, tag) = cipher.Encrypt(BindPayload);

        Assert.Equal(BindPayload, cipher.Decrypt(pack, tag));
    }

    [Fact]
    public void V2_rejects_tampered_tag()
    {
        var cipher = GreeCipher.Create(CipherVersion.V2);
        var (pack, _) = cipher.Encrypt(BindPayload);

        Assert.ThrowsAny<System.Security.Cryptography.CryptographicException>(
            () => cipher.Decrypt(pack, "AAAAAAAAAAAAAAAAAAAAAA=="));
    }

    [Fact]
    public void V1_encrypt_matches_reference_implementation()
    {
        var (pack, tag) = GreeCipher.Create(CipherVersion.V1).Encrypt(BindPayload);

        Assert.Equal("c8PTBZFeSHNh578FAb4WtmFccN4zX/O9gaCBjJM5EI+j9mrs/0p7GUTdWxmNaBUt", pack);
        Assert.Null(tag);
    }

    [Fact]
    public void Decodes_scan_reply()
    {
        const string outer = """
            {"t":"pack","i":1,"uid":0,"cid":"","tcid":"","pack":"LP24Ek0OaYogxs3iQLjL4FsSESg8wFcI8lSYoyaCphyMa9lM2RqI/KytvJ32IsGSZXrOr+MakVzzXHbghPeyiui/giRwi/22P1NeJSbhyoDt21IYC5nmTB0FSNCtGSQCtolJG75QcqjNfF0IBu3+VzvUJ9dNrqedOKg/wnsiXoEJPRFZzjLrUDkhvMjz32yVMkOVsFsTAafzePY7qSehbZIhsbG6Ck8X1+GBAEqEtdxSARmdHzsfl0hV7CQKMyULqf7+wHqDf2mz9uzNFv2ejeSQamdCPojzhBoiY0/QI0E7NZwcceL02wWBXsdkOjw4Ulrqi8VIr2r3Cmrm4wCp4K/UPK7Wvj+xDUBarOvvfc/F4lMfwIgsMrXXPFRWHjIg"}
            """;

        var pack = GreeTransport.OpenEnvelope(JsonNode.Parse(outer)!.AsObject(), GreeCipher.Create(CipherVersion.V1));

        Assert.Equal("dev", pack["t"]!.GetValue<string>());
        Assert.Equal("aabbccddeeff", pack["mac"]!.GetValue<string>());
        Assert.Equal("V3.4.M", pack["ver"]!.GetValue<string>());
    }

    [Fact]
    public void Lenient_base64_accepts_non_canonical_padding()
    {
        // Tag seen from the device: last char 'W' leaves non-zero padding bits.
        var bytes = GreeCipher.FromBase64("gzQR3ApQ+DpeCnsNh92RcW==");

        Assert.Equal(16, bytes.Length);
    }

    [Fact]
    public void Envelope_carries_tag_only_for_v2()
    {
        var payload = new JsonObject { ["t"] = "status" };

        var v1 = JsonNode.Parse(GreeTransport.BuildEnvelope("abc", GreeCipher.Create(CipherVersion.V1), payload.DeepClone().AsObject()))!;
        var v2 = JsonNode.Parse(GreeTransport.BuildEnvelope("abc", GreeCipher.Create(CipherVersion.V2), payload.DeepClone().AsObject()))!;

        Assert.Null(v1["tag"]);
        Assert.NotNull(v2["tag"]);
        Assert.Equal("abc", v2["tcid"]!.GetValue<string>());
    }
}
