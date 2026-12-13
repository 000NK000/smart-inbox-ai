# Only local, read-only Docker queries. Never time out a data-writing process
# by terminating it. Arguments are fixed CLI tokens, container names or IDs.
function Read-ProjectDocker([string[]]$Arguments, [string]$Failure, [int]$TimeoutMs = 10000) {
    if ($Arguments[0] -notin @('ps','inspect','container') -or
        ($Arguments[0] -eq 'container' -and $Arguments[1] -ne 'ls') -or
        @($Arguments | Where-Object { $_ -match '["\r\n\\]' }).Count) { throw 'Invalid Docker query.' }
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = (Get-Command docker.exe -ErrorAction Stop).Source
    $info.Arguments = ($Arguments | ForEach-Object { '"' + $_ + '"' }) -join ' '
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.StandardOutputEncoding = [Text.Encoding]::UTF8
    $process = [Diagnostics.Process]::Start($info)
    try {
        $output = $process.StandardOutput.ReadToEndAsync()
        $errors = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit($TimeoutMs)) {
            # Only this CLI reader, never Docker Desktop or any container.
            if (-not $process.HasExited) { $process.Kill() }
            throw "Docker query timed out. $Failure"
        }
        if ($process.ExitCode -ne 0) { throw $Failure }
        $null = $errors.GetAwaiter().GetResult()
        $output.GetAwaiter().GetResult().TrimEnd()
    } finally { $process.Dispose() }
}
