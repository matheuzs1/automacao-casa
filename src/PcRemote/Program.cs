using System.Net;
using System.Net.Sockets;
using System.ServiceProcess;
using PcRemote;

// Windows service:  dotnet PcRemote.dll --service
// Pointer helper:   dotnet PcRemote.dll --pointer                          (started by the service)
// Rehearsal:        dotnet PcRemote.dll --rehearse --key <file> --port <n>   (never turns anything off or clicks)
// Probe:            dotnet PcRemote.dll --probe <result file>
string? Value(string name) => Array.IndexOf(args, name) is var i and >= 0 && i + 1 < args.Length ? args[i + 1] : null;

if (Value("--probe") is { } result)
{
    File.WriteAllText(result, WindowsPower.Probe());
    return;
}

if (args.Contains("--pointer"))
{
    InputHelper.Run();
    return;
}

var keyFile = Value("--key") ?? Path.Combine(AppContext.BaseDirectory, "key");
var port = int.Parse(Value("--port") ?? "48620");

if (args.Contains("--service"))
{
    ServiceBase.Run(new RemoteService(keyFile, port));
}
else if (args.Contains("--rehearse"))
{
    void Log(string line) => Console.WriteLine($"{DateTime.Now:HH:mm:ss.fff} {line}");
    Log($"rehearsing on {port}");
    await Listener.Run(Convert.FromHexString(File.ReadAllText(keyFile).Trim()), port, new RehearsalPower(Log), new RehearsalInput(Log, new DesktopInput(Log, asService: false)), CancellationToken.None);
}

internal static class Listener
{
    public static async Task Run(byte[] key, int port, IPower power, IInput input, CancellationToken stop)
    {
        var engine = new RemoteEngine(key, power, input, TimeProvider.System);
        while (!stop.IsCancellationRequested)
        {
            try
            {
                using var udp = new UdpClient(new IPEndPoint(IPAddress.Any, port));
                // Otherwise a phone that left makes the next receive throw "connection reset".
                udp.Client.IOControl(unchecked((int)0x9800000C), [0], null);
                while (true)
                {
                    var packet = await udp.ReceiveAsync(stop);
                    if (engine.Handle(packet.Buffer) is { } reply) await udp.SendAsync(reply, packet.RemoteEndPoint, stop);
                }
            }
            catch (SocketException)
            {
                // Network going down or coming back, for example around sleep.
                await Task.Delay(1000, stop);
            }
        }
    }
}

internal sealed class RemoteService : ServiceBase
{
    private readonly string keyFile;
    private readonly int port;
    private readonly CancellationTokenSource stop = new();

    public RemoteService(string keyFile, int port)
    {
        (this.keyFile, this.port) = (keyFile, port);
        ServiceName = "PcRemote";
        CanShutdown = true;
    }

    protected override void OnStart(string[] args)
    {
        var key = Convert.FromHexString(File.ReadAllText(keyFile).Trim());
        void Log(string line) => EventLog.WriteEntry(line);
        Listener.Run(key, port, new WindowsPower(Log), new DesktopInput(Log, asService: true), stop.Token).ContinueWith(
            // Let the service manager restart us.
            t => Environment.FailFast("listener ended", t.Exception), TaskContinuationOptions.OnlyOnFaulted);
    }

    protected override void OnStop() => stop.Cancel();
    protected override void OnShutdown() => stop.Cancel();
}
