using GreeAC.Core.Model;

namespace GreeAC.Core.Tests;

public class AcStateTests
{
    [Fact]
    public void Parses_real_status_and_removes_room_temperature_offset()
    {
        // Values read from the real unit.
        var values = new Dictionary<string, int>
        {
            ["Pow"] = 1, ["Mod"] = 1, ["SetTem"] = 25, ["TemSen"] = 65, ["TemUn"] = 0, ["WdSpd"] = 3,
            ["Lig"] = 1, ["SwUpDn"] = 0, ["Tur"] = 0, ["Quiet"] = 0, ["HeatCoolType"] = 1,
        };

        var state = AcState.FromValues(values);

        Assert.True(state.Power);
        Assert.Equal(AcMode.Cool, state.Mode);
        Assert.Equal(25, state.TargetTemperature);
        Assert.Equal(25, state.RoomTemperature);
        Assert.Equal(FanSpeed.Medium, state.Fan);
        Assert.True(state.CanHeat);
    }

    [Fact]
    public void Room_temperature_without_offset_is_kept()
    {
        var state = AcState.FromValues(new Dictionary<string, int> { ["TemSen"] = 27 });

        Assert.Equal(27, state.RoomTemperature);
    }

    [Fact]
    public void Apply_keeps_room_temperature_and_clamps_target()
    {
        var state = AcState.FromValues(new Dictionary<string, int> { ["TemSen"] = 64, ["SetTem"] = 22 });

        var next = state.Apply(new Dictionary<string, int> { ["SetTem"] = 40, ["Pow"] = 1 });

        Assert.Equal(24, next.RoomTemperature);
        Assert.Equal(AcState.MaxTemperature, next.TargetTemperature);
        Assert.True(next.Power);
    }

    [Fact]
    public void Fan_command_cancels_turbo_and_quiet()
    {
        var turbo = new AcState { Turbo = true, Quiet = false };

        var next = turbo.Apply(AcCommand.Fan(FanSpeed.Low));

        Assert.False(next.Turbo);
        Assert.Equal(FanSpeed.Low, next.Fan);
    }

    [Fact]
    public void Leaving_cool_or_heat_turns_turbo_off()
    {
        var next = new AcState { Mode = AcMode.Cool, Turbo = true }.Apply(AcCommand.Mode(AcMode.Fan));

        Assert.False(next.Turbo);
        Assert.False(next.TurboAvailable);
    }
}
