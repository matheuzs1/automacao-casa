#:project ../src/GreeAC.Core/GreeAC.Core.csproj
// Live smoke test against the real unit: discover, bind, read, re-send current target temp.
using GreeAC.Core.Model;
using GreeAC.Core.Protocol;

var sw = System.Diagnostics.Stopwatch.StartNew();
var found = await GreeDiscovery.ScanAsync(TimeSpan.FromSeconds(3));
Console.WriteLine($"scan: {found.Count} device(s) in {sw.ElapsedMilliseconds} ms");
foreach (var d in found) Console.WriteLine($"  {d}");
if (found.Count == 0) return 1;

using var device = new GreeDevice(found[0]);
sw.Restart();
var binding = await device.BindAsync();
Console.WriteLine($"bind: {binding.Cipher} in {sw.ElapsedMilliseconds} ms");

sw.Restart();
var state = await device.GetStateAsync();
Console.WriteLine($"status in {sw.ElapsedMilliseconds} ms: {state}");

sw.Restart();
await device.SetAsync(AcCommand.TargetTemperature(state.TargetTemperature));
Console.WriteLine($"cmd (same SetTem={state.TargetTemperature}) ok in {sw.ElapsedMilliseconds} ms");
return 0;
