# Bangumi full-pull feasibility probe.
# Before building the table + full sync, this measures:
#   1) total anime count (type=2)
#   2) stable per-request latency after TLS warm-up
#   3) whether large offset (last page) works
#   4) field completeness rate (summary/tags/rating/total_episodes)
#   5) projected total time for a full pull
# Run (needs reachability to api.bgm.tv; keep your proxy/TUN on):
#   powershell -ExecutionPolicy Bypass -File probe-bgm.ps1
# Keep this file ASCII-only to avoid Windows PowerShell 5.1 ANSI/BOM parsing breakage.

$ErrorActionPreference = 'Stop'
$ProgressPreference   = 'SilentlyContinue'
$BASE = 'https://api.bgm.tv/v0/subjects'
$UA   = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36'
$HEAD = @{ 'User-Agent' = $UA; 'Accept' = 'application/json' }

function Get-Page([int]$limit, [int]$offset) {
    # No sort param: sort=rank filters out rank-less entries (total drops from ~29612 to ~9068),
    # so a full pull must NOT set sort.
    $url = "{0}?type=2&limit={1}&offset={2}" -f $BASE, $limit, $offset
    $sw  = [System.Diagnostics.Stopwatch]::StartNew()
    $r   = Invoke-RestMethod -Uri $url -Method Get -Headers $HEAD -TimeoutSec 20
    $sw.Stop()
    return [pscustomobject]@{ resp = $r; ms = [int]$sw.ElapsedMilliseconds }
}

Write-Host "==== 1) first page: total + field structure ====" -ForegroundColor Cyan
$p0    = Get-Page 50 0
$total = $p0.resp.total
Write-Host ("total (anime type=2) = {0}" -f $total) -ForegroundColor Green
Write-Host ("first page size      = {0}" -f $p0.resp.data.Count)
Write-Host ("first req latency    = {0} ms (includes TLS+proxy handshake)" -f $p0.ms)
Write-Host ("fields = " + (($p0.resp.data[0].PSObject.Properties.Name) -join ', '))

Write-Host "`n==== 2) next 8 pages: stable latency ====" -ForegroundColor Cyan
$samples = @()
for ($off = 50; $off -le 450; $off += 50) {
    $p = Get-Page 50 $off
    $samples += $p.ms
    $f = $p.resp.data[0]
    Write-Host ("  offset={0,-5} size={1}  {2,5} ms  sample={3} score={4}" -f `
        $off, $p.resp.data.Count, $p.ms, $f.name_cn, $f.rating.score)
    Start-Sleep -Milliseconds 400
}
$avg = [int](($samples | Measure-Object -Average).Average)
Write-Host ("stable avg latency = {0} ms/request" -f $avg) -ForegroundColor Green

Write-Host "`n==== 3) large offset: can we reach the last page ====" -ForegroundColor Cyan
foreach ($off in @(10000, 20000, 29000, ($total - 5))) {
    try {
        $p = Get-Page 5 $off
        $d = $p.resp.data
        if ($d.Count -gt 0) {
            Write-Host ("  offset={0,-6} OK size={1} first={2} {3} ms" -f $off, $d.Count, $d[0].name_cn, $p.ms) -ForegroundColor Green
        } else {
            Write-Host ("  offset={0,-6} EMPTY (out of range?)" -f $off) -ForegroundColor Yellow
        }
    } catch {
        Write-Host ("  offset={0,-6} FAIL: {1}" -f $off, $_.Exception.Message) -ForegroundColor Red
    }
    Start-Sleep -Milliseconds 400
}

Write-Host "`n==== 4) field completeness: sample ~300 rows ====" -ForegroundColor Cyan
$sumOk = 0; $tagOk = 0; $rateOk = 0; $epOk = 0; $n = 0
for ($off = 0; $off -lt 300; $off += 50) {
    $pp = Get-Page 50 $off
    foreach ($it in $pp.resp.data) {
        if ($it.summary)              { $sumOk++ }
        if ($it.tags.Count -gt 0)     { $tagOk++ }
        if ($it.rating.score -gt 0)   { $rateOk++ }
        if ($it.total_episodes -gt 0) { $epOk++ }
        $n++
    }
    Start-Sleep -Milliseconds 400
}
Write-Host ("  sample size      = {0}" -f $n)
Write-Host ("  summary cover    = {0:P0}" -f ($sumOk / $n))
Write-Host ("  tags cover       = {0:P0}" -f ($tagOk / $n))
Write-Host ("  rating cover     = {0:P0}" -f ($rateOk / $n))
Write-Host ("  total_episodes   = {0:P0}" -f ($epOk / $n))

Write-Host "`n==== 5) full-pull time projection ====" -ForegroundColor Cyan
$pages   = [math]::Ceiling($total / 50)
$perReq  = ($avg + 400) / 1000.0   # network latency + 400ms throttle gap
$secNorm = [int]($pages * $perReq)
Write-Host ("  pages needed     = {0}" -f $pages) -ForegroundColor Green
Write-Host ("  per-page cycle   = {0:N2} s (network + gap)" -f $perReq)
Write-Host ("  est time (smooth)= {0} min" -f [int]($secNorm / 60)) -ForegroundColor Green
Write-Host ("  est time (retry) = {0} ~ {1} min" -f `
    [int]($secNorm / 60 * 1.2), [int]($secNorm / 60 * 2))
Write-Host ("  anon cap 1000/hr floor = {0} min" -f ([math]::Ceiling($pages / 1000) * 60))
