param(
    [string]$BaseUrl = 'http://localhost:8080',
    [string]$TargetHost = 'localhost',
    [ValidateRange(1,65535)][int]$TargetPort = 9001
)
$ErrorActionPreference = 'Stop'
$health = Invoke-RestMethod -Uri "$BaseUrl/health"
if ($health.status -ne 'up' -or $health.worker -ne 'up') { throw 'Service is not ready' }
$body = @{ targets = @(@{host=$TargetHost;port=$TargetPort}); timeout_ms=3000 } | ConvertTo-Json -Depth 4
$probeTask = Invoke-RestMethod -Method Post -Uri "$BaseUrl/v1/probe-tasks" -ContentType 'application/json' -Body $body
if ($probeTask.status -ne 'pending' -or -not $probeTask.task_id) { throw 'Invalid acceptance response' }
$deadline = [DateTime]::UtcNow.AddSeconds(30)
do {
    $result = Invoke-RestMethod -Uri "$BaseUrl/v1/probe-tasks/$($probeTask.task_id)"
    if ($result.status -in @('completed','failed')) { break }
    Start-Sleep -Milliseconds 100
} while ([DateTime]::UtcNow -lt $deadline)
if ($result.status -ne 'completed' -or $result.results[0].reachable -ne $true) {
    throw "TCP probe did not succeed: $($result | ConvertTo-Json -Depth 6 -Compress)"
}
Write-Output "Smoke passed: task_id=$($result.task_id) outcome=$($result.results[0].outcome)"
$result
