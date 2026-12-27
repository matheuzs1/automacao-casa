# Installs PcRemote, the small Windows service that lets the phone shut down or sleep this PC:
#   C:\Program Files\PcRemote  +  service "PcRemote"  +  one firewall rule (UDP 48620, home network only).
# Run it as the normal user, with the phone on the USB cable the first time. Windows asks for
# administrator permission once. Run again after code changes; the phone keeps its key.
#   -NewKey      make a new key and send it to the phone
#   -Uninstall   remove everything
param([switch]$NewKey, [switch]$Uninstall, [switch]$Elevated, [string]$Stage)

$ErrorActionPreference = "Stop"
$name = "PcRemote"
$port = 48620
$dest = Join-Path $env:ProgramFiles $name

if ($Elevated) {
    $log = Join-Path $Stage "result.txt"
    try {
        if (Get-Service $name -ErrorAction SilentlyContinue) {
            Stop-Service $name -Force
            & sc.exe delete $name | Out-Null
            Start-Sleep 2
        }
        Get-NetFirewallRule -Name $name -ErrorAction SilentlyContinue | Remove-NetFirewallRule
        if ($Uninstall) {
            if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
            "removed" | Out-File $log -Encoding ascii
            return
        }

        # Program Files: only administrators can change what runs as the system.
        New-Item -ItemType Directory -Force $dest | Out-Null
        Copy-Item (Join-Path $Stage "app\*") $dest -Recurse -Force
        $newKeyFile = Join-Path $Stage "key"
        $key = Join-Path $dest "key"
        if (Test-Path $newKeyFile) {
            if (Test-Path $key) { Remove-Item $key -Force }
            New-Item -ItemType File $key | Out-Null
            # Readable by SYSTEM and Administrators only, set before the key is written.
            & icacls.exe $key /inheritance:r /grant "*S-1-5-18:R" "*S-1-5-32-544:F" | Out-Null
            if ($LASTEXITCODE -ne 0) { throw "could not protect the key" }
            [IO.File]::WriteAllText($key, [IO.File]::ReadAllText($newKeyFile))
            Remove-Item $newKeyFile -Force
        }

        $dotnet = Join-Path $env:ProgramFiles "dotnet\dotnet.exe"
        New-NetFirewallRule -Name $name -DisplayName "Controle do PC pelo celular" -Direction Inbound -Action Allow `
            -Protocol UDP -LocalPort $port -Program $dotnet -RemoteAddress LocalSubnet -Profile Any | Out-Null
        New-Service -Name $name -DisplayName "Controle do PC pelo celular" -StartupType Automatic `
            -Description "Desliga ou suspende este PC a pedido do celular, pela rede de casa." `
            -BinaryPathName "`"$dotnet`" `"$dest\$name.dll`" --service" | Out-Null
        & sc.exe failure $name reset= 86400 actions= restart/5000/restart/30000/restart/60000 | Out-Null

        # Ask Windows, as the same account the service uses, whether it would accept a shutdown.
        # The probe schedules one two minutes away and calls it off at once.
        $probe = Join-Path $dest "probe.txt"
        $action = New-ScheduledTaskAction -Execute $dotnet -Argument "`"$dest\$name.dll`" --probe `"$probe`""
        Register-ScheduledTask -TaskName "$name probe" -Action $action -User "S-1-5-18" -RunLevel Highest -Force | Out-Null
        Start-ScheduledTask -TaskName "$name probe"
        for ($i = 0; $i -lt 40 -and -not (Test-Path $probe); $i++) { Start-Sleep -Milliseconds 250 }
        Start-Sleep -Milliseconds 500
        Unregister-ScheduledTask -TaskName "$name probe" -Confirm:$false
        $answer = if (Test-Path $probe) { Get-Content $probe -Raw; Remove-Item $probe -Force } else { "no answer" }

        Start-Service $name
        "installed, service $((Get-Service $name).Status), shutdown probe: $answer" | Out-File $log -Encoding ascii
    } catch {
        "error: $_" | Out-File $log -Encoding ascii
    }
    return
}

$repo = Split-Path $PSScriptRoot -Parent
$stageDir = Join-Path $env:LOCALAPPDATA "GreeAC.build\pcremote-install"
if (Test-Path $stageDir) { Remove-Item $stageDir -Recurse -Force }
New-Item -ItemType Directory $stageDir | Out-Null

if (-not $Uninstall) {
    dotnet publish (Join-Path $repo "src\PcRemote\PcRemote.csproj") -c Release -o (Join-Path $stageDir "app") -v q
    if ($LASTEXITCODE -ne 0) { throw "publish failed" }

    if ($NewKey -or -not (Test-Path (Join-Path $dest "key"))) {
        $bytes = New-Object byte[] 32
        [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $hex = -join ($bytes | ForEach-Object { $_.ToString("x2") })
        $route = Get-NetRoute -DestinationPrefix "0.0.0.0/0" | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
        $mac = (Get-NetAdapter -InterfaceIndex $route.InterfaceIndex).MacAddress -replace "-", ""
        $adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
        $count = "{`"mac`":`"$mac`",`"key`":`"$hex`"}" |
            & $adb -d shell "run-as com.greeac.mobile sh -c 'mkdir -p files && cat > files/pc_setup.json && wc -c < files/pc_setup.json'"
        if ($LASTEXITCODE -ne 0 -or [int]"$count".Trim() -lt 90) { throw "the phone did not receive the key; connect it with the USB cable" }
        [IO.File]::WriteAllText((Join-Path $stageDir "key"), $hex)
        "Key sent to the phone."
    }
}

# Run a copy: a mapped or cloud drive may not exist for the administrator.
$script = Join-Path $stageDir "install.ps1"
Copy-Item $PSCommandPath $script
$arguments = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$script`" -Elevated -Stage `"$stageDir`""
if ($Uninstall) { $arguments += " -Uninstall" }
try { Start-Process powershell.exe -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList $arguments }
finally { Remove-Item (Join-Path $stageDir "key") -Force -ErrorAction SilentlyContinue }
Get-Content (Join-Path $stageDir "result.txt")
