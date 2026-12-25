# What Spotify is playing, as Windows' own media controls tell it (GSMTC): one line of JSON twice a second.
# Reads commands on its input (toggle, next, previous, seek <ms>) and ends when that input is closed.
param([string]$Art)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
$null = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime]
$asStream = [System.IO.WindowsRuntimeStreamExtensions].GetMethod('AsStreamForRead', [Type[]]@([Windows.Storage.Streams.IInputStream, Windows.Storage.Streams, ContentType = WindowsRuntime]))
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
function Wait-Op($op, [Type]$type) { $t = $asTask.MakeGenericMethod($type).Invoke($null, @($op)); if (-not $t.Wait(4000)) { throw 'timeout' }; $t.Result }
$manager = Wait-Op ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
# Not [Console]::In: its ReadLineAsync waits on the spot, and nothing else would run.
$typed = [IO.StreamReader]::new([Console]::OpenStandardInput())
$line = $typed.ReadLineAsync()
$song = ''; $picture = ''; $looks = 0
while ($true) {
    try {
        $s = $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -match 'Spotify' } | Select-Object -First 1
        while ($line.IsCompleted) {
            $c = $line.Result
            if ($null -eq $c) { exit }
            if ($s) {
                if ($c -eq 'toggle') { $null = $s.TryTogglePlayPauseAsync() }
                elseif ($c -eq 'next') { $null = $s.TrySkipNextAsync() }
                elseif ($c -eq 'previous') { $null = $s.TrySkipPreviousAsync() }
                elseif ($c -like 'seek *') { $null = $s.TryChangePlaybackPositionAsync([long]$c.Substring(5) * 10000) }
            }
            $line = $typed.ReadLineAsync()
        }
        if (-not $s) { [Console]::Out.WriteLine('{}') }
        else {
            $p = Wait-Op ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
            $now = "$($p.Title)|$($p.Artist)"
            if ($now -ne $song) { $song = $now; $picture = ''; $looks = 0 }
            # The cover can arrive a little after the name: looked at again a few times.
            if ($looks -lt 8 -and $p.Thumbnail) {
                $looks++
                if ($looks -eq 1 -or $looks -eq 4 -or $looks -eq 8) {
                    # A cover that can't be read mustn't keep the song from being told.
                    try {
                    $stream = Wait-Op ($p.Thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
                    # Read through .NET's own view of the stream: PowerShell can't reach the WinRT stream's members itself.
                    $read = $asStream.Invoke($null, @($stream))
                    $all = [IO.MemoryStream]::new()
                    $read.CopyTo($all)
                    $bytes = $all.ToArray()
                    $n = $bytes.Length
                    $file = Join-Path $Art ("{0:x8}-{1}.img" -f $song.GetHashCode(), $n)
                    [IO.File]::WriteAllBytes($file, $bytes)
                    $picture = $file
                    $read.Dispose(); $all.Dispose()
                    } catch { [Console]::Error.WriteLine($_.Exception.Message) }
                }
            }
            $t = $s.GetTimelineProperties()
            $playing = $s.GetPlaybackInfo().PlaybackStatus.ToString() -eq 'Playing'
            $at = $t.Position.TotalMilliseconds
            # Windows gives the place as it was when last told: carried on to now.
            if ($playing -and $t.LastUpdatedTime.Year -gt 2000) { $at += ([DateTimeOffset]::Now - $t.LastUpdatedTime).TotalMilliseconds }
            $end = $t.EndTime.TotalMilliseconds
            if ($end -gt 0 -and $at -gt $end) { $at = $end }
            [Console]::Out.WriteLine((@{ title = $p.Title; artist = $p.Artist; album = $p.AlbumTitle; playing = $playing; position = [long]$at; duration = [long]$end; art = $picture } | ConvertTo-Json -Compress))
        }
    } catch { [Console]::Error.WriteLine($_.Exception.Message) }
    Start-Sleep -Milliseconds 500
}
