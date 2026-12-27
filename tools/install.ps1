# Builds GreeAC (Release) and installs it for the current user:
#   %LOCALAPPDATA%\Programs\GreeAC  +  Start menu shortcut  +  start with Windows.
# Re-run after code changes to update the installed copy.
param([switch]$NoStartup)

$ErrorActionPreference = "Stop"
$repo = Split-Path $PSScriptRoot -Parent
$dest = Join-Path $env:LOCALAPPDATA "Programs\GreeAC"

# Stop the running instance (it is hosted by dotnet.exe, so match on the command line).
Get-CimInstance Win32_Process -Filter "Name = 'dotnet.exe'" |
    Where-Object { $_.CommandLine -like "*GreeAC.dll*" } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
Start-Sleep -Milliseconds 500

dotnet publish (Join-Path $repo "src\GreeAC.App\GreeAC.App.csproj") -c Release -r win-x64 --self-contained false -o $dest
if ($LASTEXITCODE -ne 0) { throw "publish failed" }

$dll = Join-Path $dest "GreeAC.dll"
dotnet $dll --install
if ($LASTEXITCODE -ne 0) { throw "shortcut creation failed" }

$conhost = Join-Path $env:SystemRoot "System32\conhost.exe"
$dotnet = (Get-Command dotnet).Source
$run = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Run"
if ($NoStartup) {
    Remove-ItemProperty -Path $run -Name GreeAC -ErrorAction SilentlyContinue
} else {
    Set-ItemProperty -Path $run -Name GreeAC -Value "`"$conhost`" --headless `"$dotnet`" `"$dll`" --background"
}

Start-Process $conhost -ArgumentList "--headless", "`"$dotnet`"", "`"$dll`"", "--background" -WorkingDirectory $dest
"Installed to $dest"
