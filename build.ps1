param(
    [string]$OutDir = "build",
    [switch]$RunTests
)

$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$out = Join-Path $root $OutDir
$classes = Join-Path $out "classes"
$testClasses = Join-Path $out "test-classes"
$driverClasses = Join-Path $out "driver-classes"
$driverJars = Join-Path $out "drivers"

if (Test-Path $classes) { Remove-Item $classes -Recurse -Force }
New-Item -ItemType Directory -Force $classes | Out-Null

$javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\javac.exe" } else { "javac.exe" }
$java  = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "java.exe" }
$jar   = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\jar.exe" } else { "jar.exe" }

function New-SourceList([string]$listFile, [string[]]$sourceRoots) {
    $lines = foreach ($sourceRoot in $sourceRoots) {
        if (-not (Test-Path $sourceRoot)) { continue }
        Get-ChildItem $sourceRoot -Recurse -Filter *.java |
            ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
    }
    Set-Content -Path $listFile -Value $lines -Encoding ASCII
}

# 核心 = 根工程 + ld-spi（ld-spi 会内嵌进 mclhr.jar，保证 -javaagent 单文件可用）
New-SourceList (Join-Path $out "main-sources.txt") @(
    (Join-Path $root "src\main\java"),
    (Join-Path $root "ld-spi\src\main\java")
)
cmd /c "`"$javac`" --release 17 -encoding UTF-8 -d `"$classes`" @`"$out\main-sources.txt`""
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 驱动 = 独立 jar，编译期只依赖 ld-spi（已包含在 $classes 里）
if (Test-Path $driverClasses) { Remove-Item $driverClasses -Recurse -Force }
if (Test-Path $driverJars) { Remove-Item $driverJars -Recurse -Force }
New-Item -ItemType Directory -Force $driverClasses, $driverJars | Out-Null
foreach ($driverDir in Get-ChildItem (Join-Path $root "drivers") -Directory -ErrorAction SilentlyContinue) {
    $sourceRoot = Join-Path $driverDir.FullName "src\main\java"
    if (-not (Test-Path $sourceRoot)) { continue }
    $target = Join-Path $driverClasses $driverDir.Name
    New-Item -ItemType Directory -Force $target | Out-Null
    $list = Join-Path $out "driver-$($driverDir.Name)-sources.txt"
    New-SourceList $list @($sourceRoot)
    cmd /c "`"$javac`" --release 17 -encoding UTF-8 -cp `"$classes`" -d `"$target`" @`"$list`""
    if ($LASTEXITCODE -ne 0) { throw "driver javac failed: $($driverDir.Name)" }
    $resources = Join-Path $driverDir.FullName "src\main\resources"
    if (Test-Path $resources) {
        Copy-Item (Join-Path $resources "*") $target -Recurse -Force
    }
    $driverJar = Join-Path $driverJars "mclhr-driver-$($driverDir.Name).jar"
    & $jar --create --file $driverJar -C $target .
    if ($LASTEXITCODE -ne 0) { throw "driver jar failed: $($driverDir.Name)" }
    Write-Host "driver: $driverJar"
}

if ($RunTests) {
    if (Test-Path $testClasses) { Remove-Item $testClasses -Recurse -Force }
    New-Item -ItemType Directory -Force $testClasses | Out-Null
    New-SourceList (Join-Path $out "test-sources.txt") @((Join-Path $root "src\test\java"))
    cmd /c "`"$javac`" --release 17 -encoding UTF-8 -cp `"$classes`" -d `"$testClasses`" @`"$out\test-sources.txt`""
    if ($LASTEXITCODE -ne 0) { throw "test javac failed" }
    $testResources = Join-Path $root "src\test\resources"
    if (Test-Path $testResources) {
        Copy-Item (Join-Path $testResources "*") $testClasses -Recurse -Force
    }
    & $java -cp "$classes;$testClasses" com.hibernet.mclhr.SelfTest
    if ($LASTEXITCODE -ne 0) { throw "self-test failed" }
    & $java -cp "$classes;$testClasses" com.hibernet.mclhr.LoaderSelfTest
    if ($LASTEXITCODE -ne 0) { throw "loader self-test failed" }
    & $java -cp "$classes;$testClasses" com.hibernet.mclhr.ext.minecraft.McSelfTest
    if ($LASTEXITCODE -ne 0) { throw "mc self-test failed" }
    & $java -cp "$classes;$testClasses" com.hibernet.mclhr.bus.BusSelfTest
    if ($LASTEXITCODE -ne 0) { throw "bus self-test failed" }
    & $java -cp "$classes;$testClasses" com.hibernet.mclhr.ext.minecraft.CatalogSelfTest
    if ($LASTEXITCODE -ne 0) { throw "catalog self-test failed" }
}

$manifest = Join-Path $out "MANIFEST.MF"
Set-Content -Path $manifest -Encoding ASCII -Value @(
    "Main-Class: com.hibernet.mclhr.MclhrCli",
    "Premain-Class: com.hibernet.mclhr.agent.MclhrAgent",
    "Agent-Class: com.hibernet.mclhr.agent.MclhrAgent",
    "Can-Redefine-Modules: true",
    "Can-Retransform-Classes: true"
)
& $jar --create --file (Join-Path $out "mclhr.jar") --manifest $manifest -C $classes .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

# 内嵌驱动：mclhr/drivers/*.jar + index.txt（没有外部驱动时默认使用）
$bundle = Join-Path $out "bundled"
Remove-Item $bundle -Recurse -Force -ErrorAction SilentlyContinue
$bundleDrivers = Join-Path $bundle "mclhr\drivers"
New-Item -ItemType Directory -Force $bundleDrivers | Out-Null
$bundledNames = @()
foreach ($driverJar in Get-ChildItem $driverJars -Filter *.jar | Sort-Object Name) {
    Copy-Item $driverJar.FullName $bundleDrivers
    $bundledNames += $driverJar.Name
}
if ($bundledNames.Count -gt 0) {
    Set-Content -Path (Join-Path $bundleDrivers "index.txt") -Value $bundledNames -Encoding ASCII
    & $jar --update --file (Join-Path $out "mclhr.jar") -C $bundle .
    if ($LASTEXITCODE -ne 0) { throw "bundle jar failed" }
}

Write-Host "built: $(Join-Path $out 'mclhr.jar')（内嵌 $($bundledNames.Count) 个驱动）"
