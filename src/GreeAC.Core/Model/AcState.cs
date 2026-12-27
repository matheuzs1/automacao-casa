namespace GreeAC.Core.Model;

/// <summary>Immutable snapshot of the air conditioner.</summary>
public sealed record AcState
{
    public const int MinTemperature = 16;
    public const int MaxTemperature = 30;

    /// <summary>Some firmwares report <c>TemSen</c> with a +40 offset.</summary>
    private const int RoomTemperatureOffset = 40;

    public bool Power { get; init; }
    public AcMode Mode { get; init; } = AcMode.Cool;
    public int TargetTemperature { get; init; } = 24;
    public int? RoomTemperature { get; init; }
    public FanSpeed Fan { get; init; }
    public bool Turbo { get; init; }
    public bool Quiet { get; init; }
    public bool Sleep { get; init; }
    public bool Light { get; init; } = true;
    public bool Health { get; init; }
    public bool XFan { get; init; }
    public bool PowerSave { get; init; }
    public bool FreshAir { get; init; }
    public VerticalSwing SwingVertical { get; init; }
    public int SwingHorizontal { get; init; }

    /// <summary>True when the unit is a heat pump (can heat).</summary>
    public bool CanHeat { get; init; } = true;

    /// <summary>Turbo is only accepted while cooling or heating.</summary>
    public bool TurboAvailable => Mode is AcMode.Cool or AcMode.Heat;

    /// <summary>Target temperature has no effect in fan-only mode.</summary>
    public bool TargetTemperatureAvailable => Mode is not AcMode.Fan;

    /// <summary>Builds a state from device values, keeping <paramref name="fallback"/> for missing keys.</summary>
    public static AcState FromValues(IReadOnlyDictionary<string, int> v, AcState? fallback = null)
    {
        var s = fallback ?? new AcState();
        int Get(string key, int current) => v.TryGetValue(key, out var value) ? value : current;
        bool GetBool(string key, bool current) => v.TryGetValue(key, out var value) ? value != 0 : current;

        var room = s.RoomTemperature;
        if (v.TryGetValue(GreeParam.RoomTemperature, out var raw) && raw != 0)
        {
            room = raw >= RoomTemperatureOffset ? raw - RoomTemperatureOffset : raw;
        }

        return s with
        {
            Power = GetBool(GreeParam.Power, s.Power),
            Mode = (AcMode)Get(GreeParam.Mode, (int)s.Mode),
            TargetTemperature = Math.Clamp(Get(GreeParam.TargetTemperature, s.TargetTemperature), MinTemperature, MaxTemperature),
            RoomTemperature = room,
            Fan = (FanSpeed)Get(GreeParam.FanSpeed, (int)s.Fan),
            Turbo = GetBool(GreeParam.Turbo, s.Turbo),
            Quiet = GetBool(GreeParam.Quiet, s.Quiet),
            Sleep = GetBool(GreeParam.Sleep, s.Sleep),
            Light = GetBool(GreeParam.Light, s.Light),
            Health = GetBool(GreeParam.Health, s.Health),
            XFan = GetBool(GreeParam.XFan, s.XFan),
            PowerSave = GetBool(GreeParam.PowerSave, s.PowerSave),
            FreshAir = GetBool(GreeParam.FreshAir, s.FreshAir),
            SwingVertical = (VerticalSwing)Get(GreeParam.VerticalSwing, (int)s.SwingVertical),
            SwingHorizontal = Get(GreeParam.HorizontalSwing, s.SwingHorizontal),
            CanHeat = GetBool(GreeParam.HeatCoolType, s.CanHeat),
        };
    }

    /// <summary>Applies a command's values on top of this state (optimistic update).</summary>
    public AcState Apply(IReadOnlyDictionary<string, int> changes) => FromValues(changes, this);
}
