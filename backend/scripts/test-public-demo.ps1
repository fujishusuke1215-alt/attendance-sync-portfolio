#Requires -Version 7.2
[CmdletBinding()]
param(
    [string]$Java = 'java',
    [string]$Npm = 'npm.cmd',
    [string]$PackagedJar = '',
    [string]$AppImage = '',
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
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$jar = Join-Path $projectRoot 'backend/target/attendance-backend-0.2.0-SNAPSHOT.jar'
if ($PackagedJar) { $jar = (Resolve-Path -LiteralPath $PackagedJar).Path }
$staticDirectory = (Join-Path $projectRoot 'frontend/dist').Replace('\', '/')
$stdout = Join-Path $env:TEMP "attendance-public-demo-$runId.out.log"
$stderr = Join-Path $env:TEMP "attendance-public-demo-$runId.err.log"
$dbContainer = $null
$appProcess = $null
$appContainer = $null
$network = $null
$environmentKeys = @(
    'SPRING_PROFILES_ACTIVE', 'ATTENDANCE_DB_URL', 'ATTENDANCE_DB_USER', 'ATTENDANCE_DB_PASSWORD',
    'ATTENDANCE_DEMO_TOKEN_KEY', 'ATTENDANCE_DEMO_QR_KEY', 'ATTENDANCE_TEST_ORIGIN',
    'ATTENDANCE_TEST_PUBLIC_DEMO', 'PORT', 'POSTGRES_PASSWORD', 'SERVER_ADDRESS'
)
$savedEnvironment = @{}
foreach ($key in $environmentKeys) {
    $savedEnvironment[$key] = [Environment]::GetEnvironmentVariable($key)
}
$engine = if ($env:DOCKER_HOST -and !$env:DOCKER_CONTEXT) {
    $env:DOCKER_HOST
} else {
    docker context inspect --format '{{.Endpoints.docker.Host}}'
    if ($LASTEXITCODE -ne 0) { throw 'Could not inspect the Docker context.' }
}
if ($engine -notmatch '^(?:npipe|unix)://') {
    throw 'This test requires a local Docker engine.'
}
if ($AppImage -and $PackagedJar) { throw 'Choose either an application image or a JAR.' }

function Read-DisposableDatabase([string]$Sql) {
    $answer = docker exec $dbContainer psql -X -q -v ON_ERROR_STOP=1 -U attendance_demo -d $database -At -c $Sql
    if ($LASTEXITCODE -ne 0 -or $null -eq $answer -or @($answer).Count -ne 1) {
        throw 'Expected one result from the disposable PostgreSQL database.'
    }
    return $answer
}

function Assert-OriginalCheckIn($Response, [long]$EpochMicros) {
    # The host can deserialize JSON as UTC or local time. Compare instants and verify the JST date.
    $instant = [datetimeoffset]::UnixEpoch.AddTicks($EpochMicros * 10L)
    $jst = $instant.ToOffset([timespan]::FromHours(9))
    if ($instant -ne [datetimeoffset]$Response.checkedAt -or
        $jst.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture) -cne $Response.date) {
        throw 'The API time or JST date differs from the original database row.'
    }
}

function Assert-DeliveryRows([string]$Expected, [string]$OriginalTimes) {
    # There is exactly one browser workspace during this part of the smoke test.
    $schema = Read-DisposableDatabase "SELECT schema_name FROM public.demo_workspace_sessions WHERE status = 'ready'"
    if ($schema -cnotmatch '^demo_[0-9a-f]{32}$') { throw 'Missing or invalid test workspace.' }
    $result = Read-DisposableDatabase @"
        SET search_path TO $schema;
        SELECT identity.state, count(*), count(s.state), COALESCE(sum(s.attempt_count), 0),
               count(*) FILTER (WHERE s.state = 'succeeded' AND s.attempt_count = 1
                               AND s.last_attempted_at = c.checked_at),
               count(DISTINCT s.last_run_id),
               string_agg((extract(epoch FROM c.checked_at) * 1000000)::bigint::text, ',' ORDER BY c.attendance_date)
        FROM employee_external_identities identity
        JOIN attendance_check_ins c ON c.employee_id = COALESCE(identity.employee_id, identity.id)
        LEFT JOIN zac_attendance_sync_state s ON s.employee_id = c.employee_id AND s.attendance_date = c.attendance_date
        WHERE identity.tenant_id = '10000000-0000-4000-8000-000000000001'
          AND identity.object_id = '20000000-0000-4000-8000-000000000011'
        GROUP BY identity.state
"@
    if (!$result.StartsWith("$Expected|", [System.StringComparison]::Ordinal)) { throw 'Unexpected new-hire delivery counts.' }
    $times = $result.Substring($Expected.Length + 1)
    if ($times -cnotmatch '^\d+,\d+$') { throw 'Expected two original check-in times.' }
    if (!$OriginalTimes) { return $times }
    if ($times -cne $OriginalTimes) { throw 'Synchronization or delivery changed the original check-in times.' }
}

try {
    foreach ($variable in (Get-ChildItem Env: | Where-Object Name -Match '^(SPRING_|ATTENDANCE_|SERVER_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)')) {
        $savedEnvironment[$variable.Name] = $variable.Value
        Remove-Item -LiteralPath $variable.PSPath
    }
    if (!$AppImage -and (!(Test-Path -LiteralPath $jar -PathType Leaf) -or
            (!$PackagedJar -and !(Test-Path -LiteralPath (Join-Path $staticDirectory 'index.html') -PathType Leaf)))) {
        throw 'Build the backend and frontend first, or supply a packaged JAR or a local image.'
    }
    $dbNetwork = @('--publish', '127.0.0.1::5432')
    if ($AppImage) {
        docker image inspect --format '{{.Id}}' $AppImage | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Build the local application image before running this test.' }
        $network = docker network create "attendance-test-$runId"
        if ($LASTEXITCODE -ne 0 -or $network -notmatch '^[a-f0-9]{64}$') { throw 'Could not create the isolated Docker network.' }
        $dbNetwork = @('--network', $network, '--network-alias', 'test-db')
    }
    $env:POSTGRES_PASSWORD = $password
    $dbContainer = docker run --detach --rm --name $containerName --memory 384m --cpus 1 --shm-size 32m `
        --tmpfs '/var/lib/postgresql/data:rw,size=256m' @dbNetwork `
        --env "POSTGRES_DB=$database" --env 'POSTGRES_USER=attendance_demo' `
        --env 'POSTGRES_PASSWORD' $Image
    if ($LASTEXITCODE -ne 0 -or $dbContainer -notmatch '^[a-f0-9]{64}$') { throw 'Could not start disposable PostgreSQL.' }

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    do {
        docker exec $dbContainer pg_isready -q -h 127.0.0.1 -U attendance_demo -d $database
        if ($LASTEXITCODE -eq 0) { break }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Disposable PostgreSQL did not become ready.' }
        Start-Sleep -Milliseconds 500
    } while ($true)
    $env:SPRING_PROFILES_ACTIVE = 'public-demo'
    $env:ATTENDANCE_DB_USER = 'attendance_demo'
    $env:ATTENDANCE_DB_PASSWORD = $password
    $env:ATTENDANCE_DEMO_TOKEN_KEY = $demoKey
    $env:ATTENDANCE_DEMO_QR_KEY = $qrKey
    if ($AppImage) {
        $env:ATTENDANCE_DB_URL = "jdbc:postgresql://test-db:5432/$database"
        $appContainer = docker run --detach --rm --pull never --network $network --memory 512m --cpus 1 `
            --publish '127.0.0.1::10000' --env ATTENDANCE_DB_URL --env ATTENDANCE_DB_USER `
            --env ATTENDANCE_DB_PASSWORD --env ATTENDANCE_DEMO_TOKEN_KEY --env ATTENDANCE_DEMO_QR_KEY $AppImage
        if ($LASTEXITCODE -ne 0 -or $appContainer -notmatch '^[a-f0-9]{64}$') { throw 'Could not start the application image.' }
        $published = docker port $appContainer '10000/tcp'
        if ($LASTEXITCODE -ne 0 -or $published -notmatch '^127\.0\.0\.1:([0-9]+)$') { throw 'Missing loopback application port.' }
        $webPort = $Matches[1]
    } else {
        $published = docker port $dbContainer '5432/tcp'
        if ($LASTEXITCODE -ne 0 -or $published -notmatch '^127\.0\.0\.1:([0-9]+)$') { throw 'Missing loopback PostgreSQL port.' }
        $env:ATTENDANCE_DB_URL = "jdbc:postgresql://127.0.0.1:$($Matches[1])/$database"
        $env:SERVER_ADDRESS = '127.0.0.1'
        $probe = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
        try {
            $probe.Start()
            $webPort = $probe.LocalEndpoint.Port
        } finally { $probe.Stop() }
        $appArguments = @('-jar', "`"$jar`"", '--spring.config.location=classpath:/', '--server.address=127.0.0.1', "--server.port=$webPort")
        if (-not $PackagedJar) {
            $staticUri = [Uri]::new($staticDirectory).AbsoluteUri
            $appArguments += "--spring.web.resources.static-locations=$staticUri/"
        }
        $appProcess = Start-Process -FilePath $Java -ArgumentList $appArguments `
            -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    }
    # Keep the disposable application secrets out of the browser and npm subprocesses.
    foreach ($key in $environmentKeys) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
    $origin = "http://127.0.0.1:$webPort"
    $env:ATTENDANCE_TEST_ORIGIN = $origin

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

    if ($health.mode -ne 'public-demo') { throw 'Unexpected readiness mode.' }
    $live = Invoke-RestMethod -Uri "$origin/health" -TimeoutSec 2
    if ($live.status -ne 'ok' -or $live.mode -ne 'public-demo') { throw 'Unexpected health response.' }

    $originHeader = @{ Origin = $origin }
    $browser = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    Invoke-WebRequest -Uri "$origin/" -WebSession $browser -TimeoutSec 10 | Out-Null
    $entry = Invoke-WebRequest -Uri "$origin/demo/start" -WebSession $browser -TimeoutSec 10
    if ($entry.StatusCode -ne 200 -or $entry.Headers['Content-Type'] -notmatch 'text/html') {
        throw 'Fixed browser-demo entry was not served as HTML.'
    }
    foreach ($asset in @('js', 'css')) {
        $match = [regex]::Match($entry.Content, "/assets/[\w.-]+\.$asset\b")
        if (!$match.Success) { throw "Missing $asset reference in the entry page." }
        $download = Invoke-WebRequest "$origin$($match.Value)" -TimeoutSec 10
        if ($download.StatusCode -ne 200 -or $download.RawContentLength -lt 100 -or
            $download.Headers['Content-Type'] -notmatch '(javascript|text/css)') {
            throw "Invalid $asset asset."
        }
    }
    $staticQr = Invoke-WebRequest -Uri "$origin/demo-start.png" -TimeoutSec 10
    if ($staticQr.StatusCode -ne 200 -or $staticQr.Headers['Content-Type'] -notmatch 'image/png') {
        throw 'The fixed start QR image was not served as a static PNG.'
    }
    $initial = Invoke-RestMethod -Uri "$origin/demo/session" -WebSession $browser -TimeoutSec 30
    if ($null -ne $initial.employee -or -not $initial.currentSampleData -or $initial.resumeAvailable -or $initial.initializedMillis -lt 1) {
        throw 'New workspace did not expose a fresh, seeded session.'
    }
    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"admin"}' | Out-Null
    $adminHeader = @{ 'X-Demo-Employee' = 'admin' }
    $adminProfile = Invoke-RestMethod -Uri "$origin/api/v1/me" -WebSession $browser -Headers $adminHeader
    if (-not $adminProfile.administrator) { throw 'Fictional administrator did not resolve.' }
    $qrBeforeStart = Invoke-RestMethod -Uri "$origin/api/v1/admin/attendance-qr" -WebSession $browser -Headers $adminHeader
    if ($null -ne $qrBeforeStart.current) { throw 'Reading the demo start page issued an office QR.' }
    $backgrounds = @(Invoke-RestMethod -Uri "$origin/api/v1/admin/qr-print-backgrounds" -WebSession $browser -Headers $adminHeader)
    if (-not ($backgrounds | Where-Object { $_.name -eq '若葉のパターン' })) {
        throw 'Fictional print background was not seeded.'
    }
    $issued = Invoke-RestMethod -Uri "$origin/api/v1/admin/attendance-qr" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -TimeoutSec 10
    $qrToken = $issued.current.token

    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"pending"}' | Out-Null
    $pendingHeader = @{ 'X-Demo-Employee' = 'pending' }
    $deniedOrigin = Invoke-RestMethod -Uri "$origin/demo/reset" -Method Post -Headers @{ Origin = 'null' } `
        -WebSession $browser -SkipHttpErrorCheck -StatusCodeVariable deniedStatus -TimeoutSec 5
    if ($deniedStatus -ne 403 -or $deniedOrigin.code -ne 'access_denied') {
        throw "Unexpected response to an opaque origin (HTTP $deniedStatus, $($deniedOrigin.GetType().Name))."
    }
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
    if ($seed.outcome -ne 'created' -or ([datetime]$seed.date).AddDays(1) -ne [datetime]$punch.date) {
        throw 'The new hire must have consecutive JST dates before the sync.'
    }
    if ($held.submitted -ne 0 -or $held.selected -ne 0 -or $held.waitingForMemberCode -ne 2) {
        throw 'Pre-sync run did not hold the new-hire rows without sending.'
    }
    $originalTimes = Assert-DeliveryRows 'pending|2|0|0|0|0'
    $yesterdayMicros, $todayMicros = $originalTimes.Split(',')
    Assert-OriginalCheckIn $seed $yesterdayMicros
    Assert-OriginalCheckIn $punch $todayMicros
    $punchJst = ([datetimeoffset]$punch.checkedAt).ToOffset([timespan]::FromHours(9)).ToString('yyyy-MM-dd HH:mm:ss.ffffff', [Globalization.CultureInfo]::InvariantCulture)

    $sync = Invoke-RestMethod -Uri "$origin/api/v1/admin/organization-sync" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    if ($sync.externalIdentitiesLinked -ne 1) { throw 'Organization sync did not link the pending identity.' }
    $sent = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    Assert-DeliveryRows 'linked|2|2|2|2|1' $originalTimes
    $again = Invoke-RestMethod -Uri "$origin/api/v1/admin/demo/attendance-batch" -Method Post -WebSession $browser `
        -Headers ($originHeader + $adminHeader) -ContentType 'application/json' -Body '{}'
    if ($sent.submitted -ne 2 -or $sent.succeeded -ne 2 -or $again.submitted -ne 0) {
        throw 'Post-sync batch did not send both rows once.'
    }

    Assert-DeliveryRows 'linked|2|2|2|2|1' $originalTimes
    $events = Invoke-RestMethod -Uri "$origin/api/v1/admin/events" -WebSession $browser -Headers $adminHeader
    $eventSeriesNames = @($events.series | ForEach-Object { $_.name })
    if ($eventSeriesNames.Count -lt 3 -or '品質保証ナレッジ会' -notin $eventSeriesNames -or '営業企画フォーラム' -notin $eventSeriesNames) {
        throw 'Comparison event series were not seeded.'
    }

    $resetResponse = Invoke-WebRequest -Uri "$origin/demo/reset" -Method Post -WebSession $browser -Headers $originHeader -TimeoutSec 15
    if ($resetResponse.StatusCode -ne 204) { throw 'The current browser workspace could not be reset.' }
    $afterReset = Invoke-RestMethod -Uri "$origin/demo/session" -WebSession $browser -TimeoutSec 30
    if ($null -ne $afterReset.employee -or -not $afterReset.currentSampleData -or $afterReset.resumeAvailable) {
        throw 'Reset did not create a clean, current browser workspace.'
    }
    Invoke-RestMethod -Uri "$origin/demo/session" -Method Post -WebSession $browser -Headers $originHeader `
        -ContentType 'application/json' -Body '{"employee":"pending"}' | Out-Null
    $oldQrStatus = 0
    try {
        Invoke-RestMethod -Uri "$origin/api/v1/me/check-ins" -Method Post -WebSession $browser -Headers ($originHeader + @{ 'X-Demo-Employee' = 'pending' }) `
            -ContentType 'application/json' -Body (@{ qrToken = $qrToken } | ConvertTo-Json -Compress) | Out-Null
    } catch { $oldQrStatus = [int]$_.Exception.Response.StatusCode }
    $resetPunch = Invoke-RestMethod -Uri "$origin/api/v1/me/check-ins/today" -WebSession $browser -Headers @{ 'X-Demo-Employee' = 'pending' }
    if ($oldQrStatus -ne 410 -or $resetPunch.status -ne 'not_yet') {
        throw "Reset QR check failed: old QR HTTP $oldQrStatus; new workspace punch status $($resetPunch.status)."
    }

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

    $env:ATTENDANCE_TEST_PUBLIC_DEMO = 'true'
    & $Npm --prefix (Join-Path $projectRoot 'frontend') run test:e2e:public
    if ($LASTEXITCODE -ne 0) { throw 'Public-demo Playwright tests failed.' }

    "PASS: fixed demo entry and static QR; fresh workspace initialized in $($initial.initializedMillis) ms; fictional background seeded; pending punch $punchJst JST; previous row $($seed.outcome); pre-sync submitted $($held.submitted), held $($held.waitingForMemberCode), attempts 0 (database); two original times verified on one delivery; linked $($sync.externalIdentitiesLinked); post-sync submitted/accepted $($sent.submitted)/$($sent.succeeded); rerun $($again.submitted); reset invalidated old QR (HTTP $oldQrStatus); second workspace $($otherToday.status); non-admin batch HTTP $denial; comparison series $($events.series.Count)."
} finally {
    foreach ($key in $savedEnvironment.Keys) {
        if ($null -eq $savedEnvironment[$key]) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($key, $savedEnvironment[$key]) }
    }
    if ($appProcess -and -not $appProcess.HasExited) {
        Stop-Process -Id $appProcess.Id -Force -ErrorAction SilentlyContinue
        [void]$appProcess.WaitForExit(5000)
    }
    foreach ($id in @($appContainer, $dbContainer)) {
        if ($id -match '^[a-f0-9]{64}$') {
            docker stop --time 5 $id | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning 'Could not stop a test container.' }
        }
    }
    if ($network -match '^[a-f0-9]{64}$') {
        docker network rm $network | Out-Null
        if ($LASTEXITCODE -ne 0) { Write-Warning 'Could not remove the test network.' }
    }
    Remove-Item -LiteralPath $stdout, $stderr -Force -ErrorAction SilentlyContinue
}
