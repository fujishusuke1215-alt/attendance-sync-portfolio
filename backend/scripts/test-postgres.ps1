#Requires -Version 7.2
[CmdletBinding()]
param(
    [string]$Maven = 'mvn',
    [string]$Image = 'postgres:17.12'
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$projectPom = Join-Path $PSScriptRoot '../pom.xml'
$engine = if ($env:DOCKER_HOST -and !$env:DOCKER_CONTEXT) {
    $env:DOCKER_HOST
} else {
    docker context inspect --format '{{.Endpoints.docker.Host}}'
    if ($LASTEXITCODE -ne 0) { throw 'Could not inspect the Docker context.' }
}
if ($engine -notmatch '^(?:npipe|unix)://') {
    throw 'The PostgreSQL test requires a local Docker engine.'
}

$runId = [Guid]::NewGuid().ToString('N')
$name = "attendance-postgres-it-$runId"
$database = "attendance_it_$runId"
$password = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$variables = 'ATTENDANCE_IT_JDBC_URL', 'ATTENDANCE_IT_DB_PASSWORD'
$previous = @{}
foreach ($variable in $variables) {
    $previous[$variable] = [Environment]::GetEnvironmentVariable($variable)
}

$containerId = docker run --detach --rm --name $name --memory 384m --cpus 1 --shm-size 32m `
    --tmpfs '/var/lib/postgresql/data:rw,size=256m' --publish '127.0.0.1::5432' `
    --env "POSTGRES_DB=$database" --env 'POSTGRES_USER=attendance_it' `
    --env "POSTGRES_PASSWORD=$password" $Image
if ($LASTEXITCODE -ne 0 -or $containerId -notmatch '^[a-f0-9]{64}$') {
    throw 'Could not start a disposable PostgreSQL container.'
}

try {
    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    do {
        docker exec $containerId pg_isready -q -h 127.0.0.1 -U attendance_it -d $database
        if ($LASTEXITCODE -eq 0) { break }
        if ([DateTime]::UtcNow -ge $deadline) {
            throw 'The disposable PostgreSQL database did not become ready.'
        }
        Start-Sleep -Milliseconds 500
    } while ($true)

    $published = docker port $containerId '5432/tcp'
    if ($LASTEXITCODE -ne 0 -or $published -notmatch '^127\.0\.0\.1:([0-9]+)$') {
        throw 'Could not determine the loopback PostgreSQL port.'
    }
    $port = $Matches[1]
    $env:ATTENDANCE_IT_JDBC_URL = "jdbc:postgresql://127.0.0.1:$port/$database"
    $env:ATTENDANCE_IT_DB_PASSWORD = $password
    docker exec $containerId postgres --version
    if ($LASTEXITCODE -ne 0) { throw 'Could not verify the PostgreSQL server version.' }

    & $Maven --batch-mode --no-transfer-progress --file $projectPom -Ppostgres-it verify
    if ($LASTEXITCODE -ne 0) { throw "Maven verification failed (exit $LASTEXITCODE)." }
} finally {
    foreach ($variable in $variables) {
        [Environment]::SetEnvironmentVariable($variable, $previous[$variable])
    }
    docker stop --time 5 $containerId | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "Could not stop disposable container $name."
    }
}
