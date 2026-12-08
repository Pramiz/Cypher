$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path $PSScriptRoot -Parent)
if (-not $env:JAVA_HOME) {
    $jdk = Get-ChildItem -Path 'C:\Program Files\Java\jdk-*','C:\Program Files\Eclipse Adoptium\jdk-*' -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
}
if (-not (Test-Path -LiteralPath 'target\cypher-1.0.0.jar')) { throw 'Build first: .\scripts\build.ps1' }
if (-not $env:JAVA_HOME) { throw 'Set JAVA_HOME to a JDK 21+ installation.' }
& (Join-Path $env:JAVA_HOME 'bin\java.exe') --enable-native-access=ALL-UNNAMED -jar target/cypher-1.0.0.jar
exit $LASTEXITCODE
