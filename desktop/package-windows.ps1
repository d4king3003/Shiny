# Arma Shiny para Windows como una carpeta portatil con su Shiny.exe:
#
#   Shiny-PC\
#     Shiny.exe        el lanzador (abre la app sin ventana de consola)
#     app\lib\*.jar    la app y sus librerias
#     runtime\         el Java con el que corre (una copia del de Android Studio)
#
# No instala nada ni toca el registro: la carpeta se puede mover o copiar a otro equipo con Windows
# de 64 bits. Uso, desde la raiz del proyecto:  powershell -ExecutionPolicy Bypass -File desktop\package-windows.ps1
param(
    [string]$JavaHome = "C:\Program Files\Android\Android Studio\jbr",
    [string]$Out = (Join-Path (Split-Path $PSScriptRoot -Parent) "Shiny-PC")
)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path "$JavaHome\bin\javaw.exe")) { throw "No hay un Java en $JavaHome (falta bin\javaw.exe)." }
$env:JAVA_HOME = $JavaHome

# Shiny open from this folder keeps running the old app while its files are replaced underneath: never package then.
# (Shiny.exe only starts Java and exits; the app itself is javaw.exe.)
$open = Get-CimInstance Win32_Process -Filter "Name='javaw.exe' or Name='java.exe'" | Where-Object { $_.CommandLine -match 'app\.shiny\.desktop\.MainKt' -and $_.ExecutablePath -like "$Out*" }
if ($open) { throw "Shiny esta abierto (proceso $($open.ProcessId -join ', ')). Cierralo y vuelve a empaquetar." }

Write-Host "1/5  Compilando la app y reuniendo sus librerias..."
Push-Location $root
try { & .\gradlew.bat :desktop:portableLibs --console=plain -q; if ($LASTEXITCODE -ne 0) { throw "La compilacion fallo." } } finally { Pop-Location }

Write-Host "2/5  Preparando la carpeta $Out ..."
if (Test-Path $Out) { Remove-Item $Out -Recurse -Force }
New-Item -ItemType Directory -Force "$Out\app" | Out-Null
Copy-Item "$root\desktop\build\portable\lib" "$Out\app\lib" -Recurse

Write-Host "3/5  Copiando el Java con el que corre..."
# Lo que la app no usa del JDK (el compilador y sus herramientas) se queda fuera.
robocopy $JavaHome "$Out\runtime" /E /XD jmods include demo sample man /XF *.pdb src.zip /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw "No se pudo copiar el Java." }
Get-ChildItem "$Out\runtime\bin" -Filter *.exe | Where-Object { $_.Name -notin "java.exe", "javaw.exe" } | Remove-Item -Force

Write-Host "4/5  Compilando el lanzador Shiny.exe..."
$csc = Get-ChildItem "C:\Windows\Microsoft.NET\Framework64\v4*" -Recurse -Filter csc.exe | Select-Object -First 1 -ExpandProperty FullName
if (-not $csc) { throw "No se encontro el compilador de C# de Windows (csc.exe)." }
$source = Join-Path $env:TEMP "ShinyLauncher.cs"
@'
using System;
using System.Diagnostics;
using System.IO;
using System.Windows.Forms;

// Abre Shiny con el Java que viene en la carpeta, sin ventana de consola.
static class ShinyLauncher
{
    [STAThread]
    static void Main()
    {
        string here = AppDomain.CurrentDomain.BaseDirectory;
        string java = Path.Combine(here, "runtime", "bin", "javaw.exe");
        string libs = Path.Combine(here, "app", "lib");
        if (!File.Exists(java) || !Directory.Exists(libs))
        {
            MessageBox.Show("Faltan las carpetas \"runtime\" y \"app\" junto a Shiny.exe. Mueve la carpeta completa, no solo el .exe.", "Shiny", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }
        // Direct3D, Skia's own choice on Windows (OpenGL opened sooner but froze every animation: measured). The AOT
        // cache, made when the folder was packaged, has Java's classes ready; without it (or if Java can't use it)
        // Shiny opens anyway.
        string flags = "-Xms256m -Xmx2g -Dfile.encoding=UTF-8 --enable-native-access=ALL-UNNAMED";
        string aot = Path.Combine(here, "app", "shiny.aot");
        // Relative to the folder (the working directory), so that the cache still fits wherever the folder is moved.
        if (File.Exists(aot)) flags += " -XX:AOTCache=app\\shiny.aot";
        var start = new ProcessStartInfo(java, flags + " -cp \"app\\lib\\*\" app.shiny.desktop.MainKt");
        start.WorkingDirectory = here;
        start.UseShellExecute = false;
        try { Process.Start(start); }
        catch (Exception e) { MessageBox.Show("Shiny no pudo abrirse: " + e.Message, "Shiny", MessageBoxButtons.OK, MessageBoxIcon.Error); }
    }
}
'@ | Set-Content $source -Encoding UTF8
$icon = Join-Path $PSScriptRoot "shiny.ico"
$args = @("/nologo", "/target:winexe", "/platform:x64", "/optimize+", "/out:$Out\Shiny.exe", "/reference:System.Windows.Forms.dll")
if (Test-Path $icon) { $args += "/win32icon:$icon" }
& $csc @args $source
if ($LASTEXITCODE -ne 0) { throw "No se pudo compilar el lanzador." }

Write-Host "5/5  Preparando el arranque rapido (Shiny se abre y se cierra solo, un minuto)..."
# Java's AOT cache: Shiny opens once with SHINY_TRAIN set, notes the classes it loads as it starts, and closes itself.
# Its data goes to a folder of its own (APPDATA), never the listener's. The flags must be the launcher's.
$train = Join-Path $env:TEMP "shiny-train"
if (Test-Path $train) { Remove-Item $train -Recurse -Force }
New-Item -ItemType Directory $train | Out-Null
$psi = New-Object System.Diagnostics.ProcessStartInfo "$Out\runtime\bin\java.exe", "-Xms256m -Xmx2g -Dfile.encoding=UTF-8 --enable-native-access=ALL-UNNAMED -XX:AOTCacheOutput=app\shiny.aot -cp app\lib\* app.shiny.desktop.MainKt"
$psi.WorkingDirectory = $Out
$psi.UseShellExecute = $false
$psi.RedirectStandardOutput = $true
$psi.RedirectStandardError = $true
$psi.EnvironmentVariables["SHINY_TRAIN"] = "1"
$psi.EnvironmentVariables["APPDATA"] = $train
$p = [System.Diagnostics.Process]::Start($psi)
$null = $p.StandardOutput.ReadToEndAsync(); $null = $p.StandardError.ReadToEndAsync()
if (-not $p.WaitForExit(240000)) { $p.Kill(); Write-Host "   (no termino a tiempo: Shiny abrira igual, solo que sin el arranque rapido)" }
Remove-Item "$Out\app\shiny.aot.config" -ErrorAction SilentlyContinue
Remove-Item $train -Recurse -Force -ErrorAction SilentlyContinue
if (Test-Path "$Out\app\shiny.aot") { Write-Host "   listo" } else { Write-Host "   (no se pudo preparar: Shiny abrira igual, solo que mas lento)" }

$size = [int]((Get-ChildItem $Out -Recurse -File | Measure-Object Length -Sum).Sum / 1MB)
Write-Host "Listo: $Out\Shiny.exe  ($size MB en total)"
