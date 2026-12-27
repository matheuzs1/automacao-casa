namespace GreeAC.Core.Model;

/// <summary>Operating mode (<c>Mod</c>).</summary>
public enum AcMode
{
    Auto = 0,
    Cool = 1,
    Dry = 2,
    Fan = 3,
    Heat = 4,
}

/// <summary>Fan speed (<c>WdSpd</c>). Three-speed units only use 1, 3 and 5.</summary>
public enum FanSpeed
{
    Auto = 0,
    Low = 1,
    MediumLow = 2,
    Medium = 3,
    MediumHigh = 4,
    High = 5,
}

/// <summary>Vertical louver (<c>SwUpDn</c>).</summary>
public enum VerticalSwing
{
    Off = 0,
    FullSwing = 1,
    FixedTop = 2,
    FixedUpperMiddle = 3,
    FixedMiddle = 4,
    FixedLowerMiddle = 5,
    FixedBottom = 6,
}

/// <summary>Device property names used by the Gree LAN protocol.</summary>
public static class GreeParam
{
    public const string Power = "Pow";
    public const string Mode = "Mod";
    public const string TargetTemperature = "SetTem";
    public const string RoomTemperature = "TemSen";
    public const string TemperatureUnit = "TemUn";
    public const string FanSpeed = "WdSpd";
    public const string FreshAir = "Air";
    public const string XFan = "Blo";
    public const string Health = "Health";
    public const string Sleep = "SwhSlp";
    public const string SleepMode = "SlpMod";
    public const string Light = "Lig";
    public const string HorizontalSwing = "SwingLfRig";
    public const string VerticalSwing = "SwUpDn";
    public const string Quiet = "Quiet";
    public const string Turbo = "Tur";
    public const string PowerSave = "SvSt";
    public const string HeatCoolType = "HeatCoolType";

    /// <summary>Properties requested on every status poll.</summary>
    public static readonly string[] StatusColumns =
    [
        Power, Mode, TargetTemperature, RoomTemperature, TemperatureUnit, FanSpeed,
        FreshAir, XFan, Health, Sleep, Light, HorizontalSwing, VerticalSwing,
        Quiet, Turbo, PowerSave, HeatCoolType,
    ];
}
