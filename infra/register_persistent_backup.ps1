$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$python = (Resolve-Path (Join-Path $root 'services/api/.venv/Scripts/pythonw.exe')).Path
$script = (Resolve-Path (Join-Path $PSScriptRoot 'persistent_backup.py')).Path
$action = New-ScheduledTaskAction -Execute $python -Argument ('"' + $script + '" --daily') -WorkingDirectory $root
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).Date.AddHours((Get-Date).Hour + 1) -RepetitionInterval (New-TimeSpan -Hours 1)
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Hours 2)
Register-ScheduledTask -TaskName 'KaiXu-Persistent-Daily-Backup' -Action $action -Trigger $trigger -Settings $settings -Description 'One verified daily PostgreSQL, S3 and Redis backup with hourly retries.'
