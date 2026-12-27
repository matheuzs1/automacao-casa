# Pairs the phone for wireless debugging. The user types the address and the pairing code.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
Write-Host ""
Write-Host "No celular: Opcoes do desenvolvedor > Depuracao por Wi-Fi >" -ForegroundColor Cyan
Write-Host "'Parear dispositivo com codigo de pareamento'" -ForegroundColor Cyan
Write-Host ""
$address = Read-Host "Digite o IP:porta que aparece nessa tela (ex.: 192.168.0.50:37123)"
& $adb pair $address
Write-Host ""
Write-Host "Procurando o celular para conectar..." -ForegroundColor Cyan
Start-Sleep -Seconds 2
& $adb mdns services
$service = (& $adb mdns services) | Select-String "_adb-tls-connect" | Select-Object -First 1
if ($service) {
    $target = ($service.ToString() -split "\s+")[-1]
    & $adb connect $target
}
& $adb devices -l
Write-Host ""
Read-Host "Pronto. Pode fechar esta janela (Enter)"
