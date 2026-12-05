<#
.SYNOPSIS
  卸载已挂载的 OPPO 轻 NAS 盘符
#>
$procs = Get-CimInstance Win32_Process | Where-Object { $_.Name -eq "rclone.exe" -and $_.CommandLine -match "my_au_nas|OPPO-Light-NAS" }
if ($procs) {
    $procs | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
    Write-Host "✅ 已安全卸载 OPPO 轻 NAS 挂载盘符。" -ForegroundColor Green
} else {
    Write-Host "ℹ️ 当前未检测到运行中的 OPPO 轻 NAS 挂载进程。" -ForegroundColor Yellow
}
