$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path $PSScriptRoot -Parent)
. (Join-Path $PSScriptRoot 'lib\Environment.ps1')
Initialize-CypherEnvironment
if (-not (Test-Path -LiteralPath 'target\cypher-1.0.0.jar')) { throw 'Build first: .\scripts\build.ps1' }
& (Join-Path $env:JAVA_HOME 'bin\java.exe') --enable-native-access=ALL-UNNAMED -jar target/cypher-1.0.0.jar
exit $LASTEXITCODE
