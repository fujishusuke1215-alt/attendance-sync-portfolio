#Requires -Version 7.2
[CmdletBinding()]
param(
    [string]$Java = 'java',
    [string]$Npm = 'npm.cmd',
    [string]$Image = 'postgres:17.12'
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$runId = [Guid]::NewGuid().ToString('N')
$containerName = "attendance-public-demo-$($runId.Substring(0, 10))"
$database = 'attendance_demo_test'
$password = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$demoKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$qrKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$jar = Join-Path $projectRoot 'backend/target/attendance-backend-0.2.0-SNAPSHOT.jar'
$staticDirectory = (Join-Path $projectRoot 'frontend/dist').Replace('\', '/')
$stdout = Join-Path $env:TEMP "attendance-public-demo-$runId.out.log"
$stderr = Join-Path $env:TEMP "attendance-public-demo-$runId.err.log"
$dbContainer = $null
$appProcess = $null
$savedEnvironment = @{}
foreach ($key in @('SPRING_PROFILES_ACTIVE', 'ATTENDANCE_DB_URL', 'ATTENDANCE_DB_USER', 'ATTENDANCE_DB_PASSWORD', 'ATTENDANCE_DEMO_TOKEN_KEY', 'ATTENDANCE_DEMO_QR_KEY', 'ATTENDANCE_TEST_ORIGIN', 'PORT')) {
    $savedEnvironment[$key] = [Environment]::GetEnvironmentVariable($key)
}

try {
    $dbContainer = docker run --detach --rm --name $containerName --memory 384m --cpus 1 --shm-size 32m `
        --tmpfs '/var/lib/postgresql/data:rw,size=256m' --publish '127.0.0.1::5432' `
        --env "POSTGRES_DB=$database" --env 'POSTGRES_USER=attendance_demo' `
        --env "POSTGRES_PASSWORD=$password" $Image
    if ($LASTEXITCODE -ne 0 -or $dbContainer -notmatch '^[a-f0-9]{64}$') { throw 'Could not start disposable PostgreSQL.' }

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    do {
        docker exec $dbContainer pg_isready -q -h 127.0.0.1 -U attendance_demo -d $database
        if ($LASTEXITCODE -eq 0) { break }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Disposable PostgreSQL did not become ready.' }
        Start-Sleep -Milliseconds 500
    } while ($true)
    $published = docker port $dbContainer '5432/tcp'
    if ($published -notmatch '^127\.0\.0\.1:([0-9]+)$') { throw 'Could not determine PostgreSQL port.' }
    $databasePort = $Matches[1]

    $webPort = Get-Random -Minimum 23000 -Maximum 45000
    $probe = [Net.Sockets.TcpClient]::new()
    try { $probe.Connect('127.0.0.1', $webPort); throw 'Selected web port is already in use.' }
    catch [System.Net.Sockets.SocketException] { }
    finally { $probe.Dispose() }
    $origin = "http://127.0.0.1:$webPort"

    $env:SPRING_PROFILES_ACTIVE = 'public-demo'
    $env:ATTENDANCE_DB_URL = "jdbc:postgresql://127.0.0.1:$databasePort/$database"
    $env:ATTENDANCE_DB_USER = 'attendance_demo'
    $env:ATTENDANCE_DB_PASSWORD = $password
    $env:ATTENDANCE_DEMO_TOKEN_KEY = $demoKey
    $env:ATTENDANCE_DEMO_QR_KEY = $qrKey
    $env:PORT = "$webPort"
    $env:ATTENDANCE_TEST_ORIGIN = $origin
    $appProcess = Start-Process -FilePath $Java -ArgumentList @('-jar', $jar, "--spring.web.resources.static-locations=file:///$staticDirectory/") `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr

    $deadline = [DateTime]::UtcNow.AddSeconds(75)
    do {
        if ($appProcess.HasExited) { throw 'Spring process exited during startup.' }
        try {
            $health = Invoke-RestMethod -Uri "$origin/health/ready" -TimeoutSec 2
            if ($health.status -eq 'ready') { break }
        } catch { }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Public demo did not become healthy.' }
        Start-Sleep -Milliseconds 500
    } while ($true)

    $originHeader = @{ Origin = $origin }
    $browser = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    Invoke-WebRequest -Uri "$origin/" -WebSession $browser -TimeoutSec 10 | Out-Null
    $initial = Invoke-RestMethod -Uri "$origin/demo/session" -WebSession $browser -TimeoutSec 30
    if ($null -ne $initial.employee) { throw 'New workspace unexpectedly has a signed-in user.' }
    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"admin"}' | Out-Null
    $adminHeader = @{ 'X-Demo-Employee' = 'admin' }
    $adminProfile = Invoke-RestMethod -Uri "$origin/api/v1/me" -WebSession $browser -Headers $adminHeader
    if (-not $adminProfile.administrator) { throw 'Fictional administrator did not resolve.' }
    $issued = Invoke-RestMethod -Uri "$origin/api/v1/admin/attendance-qr" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -TimeoutSec 10
    $qrToken = $issued.current.token

    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"pending"}' | Out-Null
    $pendingHeader = @{ 'X-Demo-Employee' = 'pending' }
    $pendingProfile = Invoke-RestMethod -Uri "$origin/api/v1/me" -WebSession $browser -Headers $pendingHeader
    if ($pendingProfile.zacStatus -ne 'pending') { throw 'New-hire account is not pending before synchronization.' }
    $punch = Invoke-RestMethod -Uri "$origin/api/v1/me/check-ins" -Method Post -WebSession $browser `
        -Headers ($originHeader + $pendingHeader) -ContentType 'application/json' `
        -Body (@{ qrToken = $qrToken } | ConvertTo-Json -Compress)

    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"admin"}' | Out-Null
    $seed = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/past-check-in" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    $held = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    if ($held.submitted -ne 0 -or $held.selected -ne 0 -or $held.waitingForMemberCode -lt 2) {
        throw 'Pre-sync run did not hold the new-hire rows without sending.'
    }

    $sync = Invoke-RestMethod -Uri "$origin/api/v1/admin/organization-sync" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    if ($sync.externalIdentitiesLinked -ne 1) { throw 'Organization sync did not link the pending identity.' }
    $sent = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    $again = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    if ($sent.submitted -ne 2 -or $sent.succeeded -ne 2 -or $again.submitted -ne 0) {
        throw 'Post-sync batch did not send both rows once.'
    }

    $events = Invoke-RestMethod -Uri "$origin/api/v1/admin/events" -WebSession $browser -Headers $adminHeader
    if ($events.series.Count -ne 1) { throw 'Fictional browser-demo event was not seeded.' }

    $secondBrowser = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    Invoke-RestMethod -Uri "$origin/demo/session" -WebSession $secondBrowser -TimeoutSec 30 | Out-Null
    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $secondBrowser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"pending"}' | Out-Null
    Invoke-RestMethod -Uri "$origin/api/v1/me" -WebSession $secondBrowser -Headers $pendingHeader | Out-Null
    $otherToday = Invoke-RestMethod -Uri "$origin/api/v1/me/check-ins/today" -WebSession $secondBrowser -Headers $pendingHeader
    $denial = 0
    try {
        Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $secondBrowser `
            -Headers ($originHeader + $pendingHeader) -ContentType 'application/json' -Body '{}' | Out-Null
    } catch { $denial = [int]$_.Exception.Response.StatusCode }
    if ($otherToday.status -ne 'not_yet' -or $denial -ne 403) {
        throw 'Workspace isolation or non-admin authorization failed.'
    }

    & $Npm --prefix (Join-Path $projectRoot 'frontend') run test:e2e:public
    if ($LASTEXITCODE -ne 0) { throw 'Public-demo Playwright tests failed.' }

    "PASS: isolated browser workspaces; pending punch $($punch.date) $($punch.checkedAt); previous row $($seed.outcome); pre-sync submitted $($held.submitted), held $($held.waitingForMemberCode); linked $($sync.externalIdentitiesLinked); post-sync submitted/accepted $($sent.submitted)/$($sent.succeeded); rerun $($again.submitted); second workspace $($otherToday.status); non-admin batch HTTP $denial; seeded event series $($events.series.Count)."
} catch {
    if (Test-Path $stderr) { Get-Content $stderr -Tail 60 }
    if (Test-Path $stdout) { Get-Content $stdout -Tail 30 }
    throw
} finally {
    foreach ($key in $savedEnvironment.Keys) { [Environment]::SetEnvironmentVariable($key, $savedEnvironment[$key]) }
    if ($appProcess -and -not $appProcess.HasExited) { Stop-Process -Id $appProcess.Id -Force -ErrorAction SilentlyContinue }
    if ($dbContainer) { docker stop --time 5 $dbContainer | Out-Null }
    Remove-Item -LiteralPath $stdout, $stderr -Force -ErrorAction SilentlyContinue
}
