# Finds the GreeAC notification icon via UI Automation and left-clicks it (dev helper).
param([string]$Shot, [int]$WaitMs = 1200)

Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms
$root = [System.Windows.Automation.AutomationElement]::RootElement
$tray = $root.FindFirst([System.Windows.Automation.TreeScope]::Children,
    (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ClassNameProperty, "Shell_TrayWnd")))
$all = $tray.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
$icon = $all | Where-Object { $_.Current.Name -like "Ar-condicionado*" } | Select-Object -First 1
if (-not $icon) { throw "GreeAC tray icon not found" }
$r = $icon.Current.BoundingRectangle
& (Join-Path $PSScriptRoot "click.ps1") -X ([int]($r.X + $r.Width / 2)) -Y ([int]($r.Y + $r.Height / 2)) -WaitMs $WaitMs -Shot $Shot
