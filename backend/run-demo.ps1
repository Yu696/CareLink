# Run from the repository root with PowerShell 7. No Docker, cloud account or private keys required.
[CmdletBinding()]
param([switch]$SkipBuild, [string]$CacheDir, [switch]$Check)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$web = Join-Path $root 'frontend'
$children = @()
$previous = @{}
foreach ($name in 'TEMP','TMP','MAVEN_OPTS','npm_config_cache','JAVA_HOME','PATH','CARELINK_DEMO_PASSWORD','VITE_GATEWAY','YU_URI','YU_PORT','GATEWAY_PORT','CARELINK_BIND','CARELINK_SERVICE_TOKEN') {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name)
}
Push-Location $PSScriptRoot
try {
    if ($CacheDir) {
        $work = [IO.Directory]::CreateDirectory($CacheDir).FullName
        $env:TEMP = $work
        $env:TMP = $work
        $env:npm_config_cache = Join-Path $work 'npm'
        $env:MAVEN_OPTS = "$env:MAVEN_OPTS `"-Dmaven.repo.local=$work\m2`" `"-Djava.io.tmpdir=$work`""
    }
    $jdk = Get-ChildItem "$env:ProgramFiles\Java" -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    if ($env:JAVA_HOME) { $env:PATH = "$env:JAVA_HOME\bin;$env:PATH" }
    foreach ($port in 8080,8081,5173) {
        if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $port) {
            throw "Port $port is in use. Stop the previous demo before starting a new one."
        }
    }
    if (!$SkipBuild) {
        & mvn.cmd -B -ntp package
        if ($LASTEXITCODE) { throw 'Maven failed.' }
        & npm.cmd --prefix $web ci --no-audit --no-fund
        if ($LASTEXITCODE) { throw 'npm ci failed.' }
    }
    $env:CARELINK_BIND = '127.0.0.1'
    $env:YU_PORT = '8081'
    $env:GATEWAY_PORT = '8080'
    $env:YU_URI = 'http://127.0.0.1:8081'
    $env:VITE_GATEWAY = 'http://127.0.0.1:8080'
    $env:CARELINK_SERVICE_TOKEN = ''
    $env:CARELINK_DEMO_PASSWORD = [guid]::NewGuid().ToString('N').Substring(0,16)
    $log = Join-Path $env:TEMP "carelink-demo-$PID"
    [IO.Directory]::CreateDirectory($log) | Out-Null
    Write-Host "Service logs: $log"
    foreach ($app in 'yu','gateway') {
        $jar = "carelink-$app/target/carelink-$app-0.1.0-SNAPSHOT.jar"
        if (!(Test-Path $jar)) { throw "Build $jar first without -SkipBuild." }
        $children += Start-Process -FilePath (Get-Command java.exe).Source -WorkingDirectory $PSScriptRoot `
            -ArgumentList @('-Xmx384m','-XX:ActiveProcessorCount=3',"`"-Djava.io.tmpdir=$log`"","`"-Duser.home=$log`"",'-jar',$jar,'--spring.profiles.active=demo') `
            -WindowStyle Hidden -PassThru -RedirectStandardOutput "$log/$app.log" -RedirectStandardError "$log/$app.err"
    }
    $ready = $false
    for ($i = 0; $i -lt 90; $i++) {
        if ($children | Where-Object HasExited) { throw "Service exited. Check $log" }
        try {
            $null = Invoke-RestMethod -Uri 'http://127.0.0.1:8081/v3/api-docs' -TimeoutSec 3
            $result = Invoke-WebRequest 'http://127.0.0.1:8080/api/v1/auth/me' -SkipHttpErrorCheck -TimeoutSec 3
            if ($result.StatusCode -eq 401) { $ready = $true; break }
        } catch { }
        Start-Sleep -Seconds 2
    }
    if (!$ready) { throw "Startup timeout. Check $log" }
    $demoPassword = $env:CARELINK_DEMO_PASSWORD
    $env:CARELINK_DEMO_PASSWORD = ''
    $children += Start-Process -FilePath (Get-Command node.exe).Source -WorkingDirectory $web `
        -ArgumentList 'node_modules/vite/bin/vite.js' -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$log/web.log" -RedirectStandardError "$log/web.err"
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        if ($children | Where-Object HasExited) { throw "Service exited. Check $log" }
        try {
            $null = Invoke-WebRequest 'http://127.0.0.1:5173/login' -TimeoutSec 3
            $ready = $true
            break
        } catch { }
        Start-Sleep -Seconds 1
    }
    if (!$ready) { throw "Vite startup timeout. Check $log" }
    if ($Check) {
        $url = 'http://127.0.0.1:5173/api/v1/auth'
        $body = @{username = 'demo_patient'; password = $demoPassword} | ConvertTo-Json
        $login = Invoke-RestMethod -Uri "$url/login" -Method Post -ContentType 'application/json' -Body $body
        $headers = @{Authorization = "Bearer $($login.data.token)"}
        $me = Invoke-RestMethod -Uri "$url/me" -Headers $headers
        if ($me.data.userId -ne '1002' -or $me.data.roles -notcontains 'PATIENT') { throw 'Invalid identity' }
        $null = Invoke-RestMethod -Uri "$url/logout" -Method Post -Headers $headers
        Write-Host 'PASS: Vite -> Gateway -> Yu login, identity, logout'
    } else {
        Write-Host 'Login: http://127.0.0.1:5173    Swagger: http://127.0.0.1:8081/swagger-ui/index.html'
        Write-Host 'Temporary users: demo_patient, demo_doctor, demo_admin'
        Write-Host "One-run demo password: $demoPassword"
        Write-Host 'Press Ctrl+C to stop the demo.'
        while (!($children | Where-Object HasExited)) { Start-Sleep -Seconds 1 }
        throw "Service exited. Check $log"
    }
} finally {
    foreach ($child in $children) {
        if (!$child.HasExited) { Stop-Process -InputObject $child -ErrorAction SilentlyContinue }
    }
    foreach ($entry in $previous.GetEnumerator()) { [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value) }
    Pop-Location
}
