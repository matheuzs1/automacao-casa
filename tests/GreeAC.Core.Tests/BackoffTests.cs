namespace GreeAC.Core.Tests;

/// <summary>The Wi-Fi module is fragile: retries must slow down and subnet scans must stay rare.</summary>
public class BackoffTests
{
    [Theory]
    [InlineData(1, 3)]
    [InlineData(3, 9)]
    [InlineData(10, 30)]
    [InlineData(11, 60)]
    [InlineData(20, 60)]
    [InlineData(21, 300)]
    [InlineData(5000, 300)]
    public void Retry_delay_grows_to_the_idle_interval(int failures, int seconds) =>
        Assert.Equal(TimeSpan.FromSeconds(seconds), AcController.RetryDelay(failures));

    [Fact]
    public void Scans_on_third_failure_then_every_tenth() =>
        Assert.Equal([3, 10, 20, 30], Enumerable.Range(0, 35).Where(AcController.ShouldRescan));
}
