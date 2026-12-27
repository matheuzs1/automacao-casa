// Minimal OutputDebugString listener (dev aid): prints debug output for N seconds.
// Usage: dotnet run tools/dbgview.cs -- <seconds>
using System.IO.MemoryMappedFiles;
using System.Text;

var seconds = args.Length > 0 ? int.Parse(args[0]) : 15;
using var bufferReady = new EventWaitHandle(false, EventResetMode.AutoReset, "DBWIN_BUFFER_READY");
using var dataReady = new EventWaitHandle(false, EventResetMode.AutoReset, "DBWIN_DATA_READY");
using var mmf = MemoryMappedFile.CreateOrOpen("DBWIN_BUFFER", 4096);
using var view = mmf.CreateViewAccessor();

var until = DateTime.UtcNow.AddSeconds(seconds);
Console.WriteLine("listening");
while (DateTime.UtcNow < until)
{
    bufferReady.Set();
    if (!dataReady.WaitOne(500))
    {
        continue;
    }

    var pid = view.ReadInt32(0);
    var bytes = new byte[4092];
    view.ReadArray(4, bytes, 0, bytes.Length);
    var end = Array.IndexOf(bytes, (byte)0);
    var text = Encoding.Default.GetString(bytes, 0, end < 0 ? bytes.Length : end).TrimEnd();
    Console.WriteLine($"[{pid}] {text}");
}
