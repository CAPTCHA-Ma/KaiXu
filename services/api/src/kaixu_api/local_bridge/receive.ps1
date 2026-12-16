# Read only the user-selected foreground WeChat UI. No focus, input or coordinates.
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public class Foreground81 {
  [DllImport("user32.dll")]
  public static extern IntPtr GetForegroundWindow();
}
"@
$client = Get-Process -Id ([int]$env:KX_PID)
if ($client.ProcessName -notin @('WeChat', 'Weixin')) { exit 1 }
$handle = $client.MainWindowHandle
if ($handle -eq 0 -or [Foreground81]::GetForegroundWindow() -ne $handle) { exit 1 }
$window = [System.Windows.Automation.AutomationElement]::FromHandle($handle)
$condition = [System.Windows.Automation.PropertyCondition]::new(
    [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
    [System.Windows.Automation.ControlType]::Button
)
$buttons = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants, $condition)
$download = [string][char]0x4e0b + [char]0x8f7d
$allowed = @("$download $env:KX_NAME ($env:KX_SIZE B)", "Download $env:KX_NAME ($env:KX_SIZE B)")
$candidates = @($buttons | Where-Object {
    $_.Current.IsEnabled -and -not $_.Current.IsOffscreen -and
    $_.Current.ProcessId -eq $client.Id -and $_.Current.Name -cin $allowed
})
if ($candidates.Count -gt 1) { exit 2 }
if ($candidates.Count -ne 1) { exit 1 }
$button = $candidates[0]
$invoke = $button.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern)
if ([Foreground81]::GetForegroundWindow() -ne $handle -or
    $button.Current.Name -cnotin $allowed -or $button.Current.IsOffscreen) { exit 1 }
$invoke.Invoke()
exit 0
