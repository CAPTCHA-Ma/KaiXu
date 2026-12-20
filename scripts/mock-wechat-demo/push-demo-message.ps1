param(
    [string]$GroupId = "demo-group-se-class@chatroom",
    [string]$SenderId = "demo_teacher_zhang",
    [string]$SenderName = "张老师",
    [string]$Text = "【现场演示新通知】终期答辩顺序表已发布，请各组在今天 18:00 前核对本组汇报教室与演示顺序。"
)

$ErrorActionPreference = 'Stop'
$snapPath = Join-Path $PSScriptRoot 'snapshot\demo-wechat-export.json'
if (-not (Test-Path $snapPath)) {
    Write-Error "未找到演示快照文件：$snapPath"
    exit 1
}

$raw = Get-Content -Raw -Encoding UTF8 $snapPath
$data = $raw | ConvertFrom-Json
$group = $data.groups | Where-Object { $_.groupId -eq $GroupId } | Select-Object -First 1
if (-not $group) {
    Write-Error "快照中未找到群组：$GroupId"
    exit 1
}

$tz = [System.TimeZoneInfo]::FindSystemTimeZoneById('China Standard Time')
$nowShanghai = [System.TimeZoneInfo]::ConvertTime([DateTimeOffset]::UtcNow, $tz).ToString('yyyy-MM-ddTHH:mm:ss+08:00')
$msgId = "demo-live-" + ([Guid]::NewGuid().ToString('N').Substring(0, 12))

$newMsg = [PSCustomObject]@{
    messageId   = $msgId
    senderId    = $SenderId
    senderName  = $SenderName
    occurredAt  = $nowShanghai
    text        = $Text
    attachments = @()
}

$list = [System.Collections.ArrayList]@($group.messages)
[void]$list.Add($newMsg)
$group.messages = $list.ToArray()

$tmpPath = Join-Path (Split-Path $snapPath -Parent) ("demo-wechat-export." + [Guid]::NewGuid().ToString('N').Substring(0, 8) + ".tmp")
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$jsonOut = ($data | ConvertTo-Json -Depth 12) + "`n"
[System.IO.File]::WriteAllText($tmpPath, $jsonOut, $utf8NoBom)
Move-Item -Path $tmpPath -Destination $snapPath -Force

Write-Host "已原子写入新演示消息（$msgId | $nowShanghai | $SenderName）"
Write-Host "请回到 KaiXu 桌面端等待约 2-3 秒，观察工作区自动推送、未读红点与右上角聚合提醒。"
