using GreeAC.Core.Model;
using Windows.UI;

namespace GreeAC.App.Services;

/// <summary>Colors, names and glyphs for each mode, fan speed and swing setting.</summary>
internal static class ModePalette
{
    public static readonly Color Off = Color.FromArgb(255, 128, 136, 148);

    public static Color For(AcMode mode) => mode switch
    {
        AcMode.Cool => Color.FromArgb(255, 47, 140, 255),
        AcMode.Heat => Color.FromArgb(255, 255, 122, 47),
        AcMode.Dry => Color.FromArgb(255, 22, 178, 166),
        AcMode.Fan => Color.FromArgb(255, 76, 186, 112),
        _ => Color.FromArgb(255, 150, 110, 255),
    };

    public static string Name(AcMode mode) => mode switch
    {
        AcMode.Cool => "Frio",
        AcMode.Heat => "Quente",
        AcMode.Dry => "Desumidificar",
        AcMode.Fan => "Ventilar",
        _ => "Automático",
    };

    public static string Glyph(AcMode mode) => mode switch
    {
        AcMode.Cool => "",
        AcMode.Heat => "",
        AcMode.Dry => "",
        AcMode.Fan => "",
        _ => "",
    };

    /// <summary>Present participle used in the subtitle ("Resfriando até 23 °C").</summary>
    public static string Action(AcMode mode) => mode switch
    {
        AcMode.Cool => "Resfriando",
        AcMode.Heat => "Aquecendo",
        AcMode.Dry => "Desumidificando",
        AcMode.Fan => "Ventilando",
        _ => "Automático",
    };

    public static string Name(FanSpeed speed) => speed switch
    {
        FanSpeed.Low => "Baixa",
        FanSpeed.MediumLow => "Média-baixa",
        FanSpeed.Medium => "Média",
        FanSpeed.MediumHigh => "Média-alta",
        FanSpeed.High => "Alta",
        _ => "Auto",
    };

    public static string Name(VerticalSwing swing) => swing switch
    {
        VerticalSwing.FullSwing => "Oscilando",
        VerticalSwing.FixedTop => "Para cima",
        VerticalSwing.FixedUpperMiddle => "Meio-alto",
        VerticalSwing.FixedMiddle => "Meio",
        VerticalSwing.FixedLowerMiddle => "Meio-baixo",
        VerticalSwing.FixedBottom => "Para baixo",
        _ => "Fixa",
    };

    /// <summary>How fast the airflow animation runs for the current fan setting.</summary>
    public static double AirflowSpeed(AcState s)
    {
        if (s.Turbo)
        {
            return 2.0;
        }

        if (s.Quiet)
        {
            return 0.5;
        }

        return s.Fan switch
        {
            FanSpeed.Low => 0.6,
            FanSpeed.MediumLow => 0.8,
            FanSpeed.Medium => 1.0,
            FanSpeed.MediumHigh => 1.25,
            FanSpeed.High => 1.55,
            _ => 1.0,
        };
    }
}
