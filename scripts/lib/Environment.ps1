# Shared Windows environment setup; no changes to persistent system settings.
function Initialize-CypherEnvironment {
    if (-not $env:JAVA_HOME) {
        $jdk = Get-ChildItem -Path 'C:\Program Files\Java\jdk-*','C:\Program Files\Eclipse Adoptium\jdk-*' -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    }
    if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
        throw 'Install JDK 21 or newer and set JAVA_HOME to its installation folder.'
    }
}
