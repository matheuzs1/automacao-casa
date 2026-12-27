# Clicks the screen at (X, Y) and optionally saves a screenshot of a region (dev helper).
param([int]$X, [int]$Y, [string]$Shot, [int[]]$Region = @(1900, 700, 660, 740), [int]$WaitMs = 900)

Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class M {
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint dx, uint dy, uint d, UIntPtr e);
}
"@

if ($X -gt 0) {
    [M]::SetCursorPos($X, $Y) | Out-Null
    Start-Sleep -Milliseconds 120
    [M]::mouse_event(0x2, 0, 0, 0, [UIntPtr]::Zero)
    [M]::mouse_event(0x4, 0, 0, 0, [UIntPtr]::Zero)
}
Start-Sleep -Milliseconds $WaitMs
if ($Shot) {
    $b = New-Object System.Drawing.Bitmap $Region[2], $Region[3]
    $g = [System.Drawing.Graphics]::FromImage($b)
    $g.CopyFromScreen($Region[0], $Region[1], 0, 0, $b.Size)
    $b.Save($Shot)
    $Shot
}
