namespace GreeAC.Core.Model;

/// <summary>Builds the property sets sent with a <c>cmd</c> packet.</summary>
public static class AcCommand
{
    public static Dictionary<string, int> Power(bool on) => new() { [GreeParam.Power] = on ? 1 : 0 };

    public static Dictionary<string, int> TargetTemperature(int celsius) => new()
    {
        [GreeParam.TemperatureUnit] = 0,
        [GreeParam.TargetTemperature] = Math.Clamp(celsius, AcState.MinTemperature, AcState.MaxTemperature),
    };

    public static Dictionary<string, int> Mode(AcMode mode)
    {
        var values = new Dictionary<string, int> { [GreeParam.Mode] = (int)mode };
        if (mode is not (AcMode.Cool or AcMode.Heat))
        {
            values[GreeParam.Turbo] = 0;
        }

        return values;
    }

    /// <summary>Picking an explicit speed cancels turbo and quiet, like the remote does.</summary>
    public static Dictionary<string, int> Fan(FanSpeed speed) => new()
    {
        [GreeParam.FanSpeed] = (int)speed,
        [GreeParam.Turbo] = 0,
        [GreeParam.Quiet] = 0,
    };

    public static Dictionary<string, int> Turbo(bool on) => on
        ? new() { [GreeParam.Turbo] = 1, [GreeParam.Quiet] = 0 }
        : new() { [GreeParam.Turbo] = 0 };

    public static Dictionary<string, int> Quiet(bool on) => on
        ? new() { [GreeParam.Quiet] = 1, [GreeParam.Turbo] = 0 }
        : new() { [GreeParam.Quiet] = 0 };

    public static Dictionary<string, int> Sleep(bool on) => new()
    {
        [GreeParam.Sleep] = on ? 1 : 0,
        [GreeParam.SleepMode] = on ? 1 : 0,
    };

    public static Dictionary<string, int> Swing(VerticalSwing swing) => new() { [GreeParam.VerticalSwing] = (int)swing };

    public static Dictionary<string, int> Light(bool on) => new() { [GreeParam.Light] = on ? 1 : 0 };

    public static Dictionary<string, int> Health(bool on) => new() { [GreeParam.Health] = on ? 1 : 0 };

    public static Dictionary<string, int> XFan(bool on) => new() { [GreeParam.XFan] = on ? 1 : 0 };

    public static Dictionary<string, int> PowerSave(bool on) => new() { [GreeParam.PowerSave] = on ? 1 : 0 };
}
