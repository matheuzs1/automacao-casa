# Taps the on-screen element whose text matches -Text (via uiautomator dump). Dev helper.
param([Parameter(Mandatory)][string]$Text, [string]$Device = "192.168.0.60:37123")

$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s $Device shell uiautomator dump /data/local/tmp/ui.xml | Out-Null
[xml]$ui = & $adb -s $Device shell cat /data/local/tmp/ui.xml
$node = $ui.SelectNodes("//node") | Where-Object { $_.text -eq $Text -or $_.'content-desc' -eq $Text } | Select-Object -First 1
if (-not $node) { throw "'$Text' not on screen" }
$b = [regex]::Matches($node.bounds, "\d+") | ForEach-Object { [int]$_.Value }
$x = [int](($b[0] + $b[2]) / 2); $y = [int](($b[1] + $b[3]) / 2)
& $adb -s $Device shell input tap $x $y
"tapped '$Text' at $x,$y"
