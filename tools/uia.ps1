# Invokes a control in the GreeAC window by its automation name (dev helper for UI tests).
param([Parameter(Mandatory)][string]$Name, [int]$Times = 1)

Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$p = Get-Process dotnet | Where-Object { $_.MainWindowTitle -eq "Ar-condicionado" } | Select-Object -First 1
if (-not $p) { throw "GreeAC window not visible" }
$root = [System.Windows.Automation.AutomationElement]::FromHandle($p.MainWindowHandle)
$cond = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::NameProperty, $Name)
$el = $root.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $cond)
if (-not $el) { throw "control '$Name' not found" }
for ($i = 0; $i -lt $Times; $i++) {
    $pattern = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$pattern)) { $pattern.Invoke() }
    elseif ($el.TryGetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern, [ref]$pattern)) { $pattern.Toggle() }
    else { throw "control '$Name' has no invoke/toggle pattern" }
    Start-Sleep -Milliseconds 150
}
"invoked '$Name' x$Times"
