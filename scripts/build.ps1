param([Parameter(ValueFromRemainingArguments=$true)][string[]]$MavenArgs)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
Set-Location -LiteralPath $projectRoot
if (-not $env:JAVA_HOME) {
    $jdk = Get-ChildItem -Path 'C:\Program Files\Java\jdk-*','C:\Program Files\Eclipse Adoptium\jdk-*' -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
}
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    throw 'Install JDK 21 or newer and set JAVA_HOME to its installation folder.'
}
$mavenVersion = '3.9.9'
$maven = Join-Path $projectRoot ".tools\apache-maven-$mavenVersion\bin\mvn.cmd"
if (-not (Test-Path -LiteralPath $maven)) {
    $toolsDirectory = Join-Path $projectRoot '.tools'
    New-Item -ItemType Directory -Path $toolsDirectory -Force | Out-Null
    $archive = Join-Path $toolsDirectory 'maven.zip'
    $url = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$mavenVersion/apache-maven-$mavenVersion-bin.zip"
    Invoke-WebRequest -Uri $url -OutFile $archive
    $expected = (Invoke-WebRequest -Uri "$url.sha512").Content.Trim().Split(' ')[0]
    $actual = (Get-FileHash -LiteralPath $archive -Algorithm SHA512).Hash
    if ($actual -ine $expected) { throw 'Maven archive checksum mismatch.' }
    Expand-Archive -LiteralPath $archive -DestinationPath $toolsDirectory -Force
}
if (-not $MavenArgs) { $MavenArgs = @('clean','verify') }
& $maven --batch-mode --no-transfer-progress @MavenArgs
exit $LASTEXITCODE
