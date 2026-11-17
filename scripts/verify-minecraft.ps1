# 无头验证 mclhr 的 Minecraft 兼容层。
#
# 前提：本机已有一个测试目录，包含安装好的服务端（由 installers 生成）：
#   <Root>/installs/forge-1.20.1     Forge 1.20.1（Bootstraplauncher + args 文件）
#   <Root>/installs/forge-26.3       Forge 26.3（shim jar）
#   <Root>/installs/neoforge-26.3    NeoForge 26.3（FancyModLoader + startup 主类）
#   <Root>/installs/fabric-26.3      Fabric 26.3（versions/ + maven 布局 libraries/）
#   <Root>/build/test-forge-mod.jar  带 JarJar 嵌套库的 Forge 测试模组
#   <Root>/build/test-fabric-mod.jar 带 JiJ 嵌套库的 Fabric 测试模组
#   <Root>/downloads/Connector-*.jar、fabric-api-*.jar（信雅互联 + FFAPI）
#
# 用法（在 mclhr 仓库内）：
#   pwsh -NoProfile -File scripts\verify-minecraft.ps1
#   pwsh -NoProfile -File scripts\verify-minecraft.ps1 -SkipNeoForge
# 默认使用仓库内 build/mclhr.jar 与 build/drivers；测试模组由 testmods/ 构建。
param(
    [string]$Root = "K:\MCLHR-MC-TEST",
    [string]$MclhrJar = "",
    [string]$Java17 = "C:\Program Files\Microsoft\jdk-17.0.4.101-hotspot\bin\java.exe",
    [string]$Java21 = "C:\Program Files\Microsoft\jdk-21.0.5.11-hotspot\bin\java.exe",
    [string]$Java25 = "C:\Program Files\Microsoft\jdk-25.0.3.9-hotspot\bin\java.exe",
    [string]$DriversDir = "",
    [switch]$SkipNeoForge,
    [switch]$SkipForge26
)

$ErrorActionPreference = "Stop"
$logDir = Join-Path $Root "logs"
New-Item -ItemType Directory -Force $logDir | Out-Null

# 驱动目录 / jar 默认取本仓库构建产物
if (-not $MclhrJar) { $MclhrJar = Join-Path (Split-Path $PSScriptRoot) "build\mclhr.jar" }
if (-not (Test-Path $MclhrJar)) { throw "找不到 mclhr.jar：$MclhrJar（先运行 build.ps1）" }
if (-not $DriversDir) { $DriversDir = Join-Path (Split-Path $PSScriptRoot) "build\drivers" }
Write-Host "mclhr jar: $MclhrJar"
Write-Host "驱动目录: $DriversDir"

# 外部模组目录（验证「模组可以不放在实例 mods/ 里」）
$sharedFabricMods = Join-Path $Root "shared-mods"
$sharedNeoMods = Join-Path $Root "shared-mods-neoforge"
$sharedForgeMods = Join-Path $Root "shared-mods-forge"
New-Item -ItemType Directory -Force $sharedFabricMods, $sharedNeoMods, $sharedForgeMods | Out-Null
Copy-Item (Join-Path $Root "build/test-fabric-mod.jar") $sharedFabricMods -Force -ErrorAction SilentlyContinue
Copy-Item (Join-Path $Root "build/test-neoforge-mod.jar") $sharedNeoMods -Force -ErrorAction SilentlyContinue
Copy-Item (Join-Path $Root "build/test-forge-mod.jar") $sharedForgeMods -Force -ErrorAction SilentlyContinue

# 清理上次异常中断留下的服务端进程：
#  - 命令行里带测试目录的 java 进程（启动器 + 常规服务端）
#  - 占用 25565 的进程（agent-only 模式下的服务端命令行不含测试目录，只能按端口找）
function Stop-StrayServers {
    $killed = @()
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($Root) } |
        ForEach-Object { $killed += $_.ProcessId }
    Get-NetTCPConnection -LocalPort 25565 -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique |
        ForEach-Object { $killed += $_ }
    foreach ($id in ($killed | Select-Object -Unique)) {
        if ($id -and (Get-Process -Id $id -ErrorAction SilentlyContinue)) {
            Write-Host "清理残留服务端进程 PID=$id"
            Stop-Process -Id $id -Force -ErrorAction SilentlyContinue
        }
    }
    for ($i = 0; $i -lt 30; $i++) {
        if (-not (Get-NetTCPConnection -LocalPort 25565 -ErrorAction SilentlyContinue)) { break }
        Start-Sleep -Milliseconds 500
    }
}

function Clear-Mods([string]$instance) {
    $mods = Join-Path $instance "mods"
    New-Item -ItemType Directory -Force $mods | Out-Null
    for ($attempt = 0; $attempt -lt 5; $attempt++) {
        $files = Get-ChildItem $mods -File -Filter *.jar -ErrorAction SilentlyContinue
        if (-not $files) { break }
        $files | ForEach-Object { Remove-Item $_.FullName -Force -ErrorAction SilentlyContinue }
        Start-Sleep -Milliseconds 500
    }
    return $mods
}

function Add-Mods([string]$instance, [string[]]$jars) {
    $mods = Clear-Mods $instance
    foreach ($jar in $jars) {
        if (-not (Test-Path $jar)) { throw "缺少模组: $jar" }
        Copy-Item $jar $mods -Force
    }
}

$results = New-Object System.Collections.Generic.List[object]

function Invoke-Scenario {
    param(
        [string]$Name,
        [string]$Instance,
        [string]$Java,
        [string]$Version,
        [string]$StopOn,
        [string[]]$Mods = @(),
        [string[]]$ModDirs = @(),
        [switch]$Agent,
        [switch]$Drivers,
        [switch]$NoDrivers,
        [switch]$Materialize,
        [string]$Side = "server"
    )
    $instancePath = Join-Path $Root "installs/$Instance"
    if (-not (Test-Path $instancePath)) {
        $results.Add([pscustomobject]@{ Name = $Name; Status = "SKIP"; Detail = "安装目录不存在: $instancePath" })
        return
    }
    Add-Mods $instancePath $Mods

    Stop-StrayServers
    $log = Join-Path $logDir ("$Name.log")
    $arguments = @(
        "-cp", $MclhrJar,
        "com.hibernet.mclhr.ext.minecraft.McCli", "run",
        "--instance", $instancePath,
        "--side", $Side,
        "--java", $Java,
        "--extra-arg", "nogui",
        "--stop-on", $StopOn,
        "--timeout", "300"
    )
    if ($Version) { $arguments += @("--version", $Version) }
    if ($Agent) { $arguments += @("--agent", $MclhrJar) }
    if ($Drivers) { $arguments += @("--drivers", $DriversDir) }
    if ($NoDrivers) { $arguments += @("--no-drivers") }
    if ($Materialize) { $arguments += @("--materialize") }
    foreach ($dir in $ModDirs) { $arguments += @("--mod-dir", $dir) }

    $started = Get-Date
    $output = & $Java21 @arguments 2>&1
    $exit = $LASTEXITCODE
    $output | Set-Content -Path $log -Encoding UTF8

    $text = ($output | Out-String)
    $ok = ($exit -eq 0) -and ($text -match [regex]::Escape($StopOn))
    $seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    $status = if ($ok) { "PASS" } else { "FAIL" }
    $detail = if ($ok) { "${seconds}s，命中 '$StopOn'" } else { "exit=$exit，未命中 '$StopOn'（见 $log）" }
    $results.Add([pscustomobject]@{ Name = $Name; Status = $status; Detail = $detail })
    if (-not $ok) {
        Write-Host "--- $Name 输出尾部 ---"
        $output | Select-Object -Last 15
    }
}

$build = Join-Path $Root "build"
$downloads = Join-Path $Root "downloads"
$connector = Get-ChildItem $downloads -Filter "Connector-*.jar" | Select-Object -First 1
$ffapi = Get-ChildItem $downloads -Filter "fabric-api-*.jar" | Select-Object -First 1

$forgeMod = Join-Path $build "test-forge-mod.jar"
$fabricMod = Join-Path $build "test-fabric-mod.jar"
$neoforgeMod = Join-Path $build "test-neoforge-mod.jar"

$needBuild = -not (Test-Path $forgeMod) -or -not (Test-Path $fabricMod)
$needNeoBuild = (-not $SkipNeoForge) -and (Test-Path (Join-Path $Root "installs/neoforge-26.3")) -and (-not (Test-Path $neoforgeMod))
if ($needNeoBuild) {
    $needBuild = $true
}
if ($needBuild) {
    Write-Host "构建验证用测试模组（Fabric JiJ / Forge JarJar / NeoForge）..."
    & pwsh -NoProfile -File (Join-Path $PSScriptRoot "build-testmods.ps1") `
        -Root $Root -JavaHome (Split-Path (Split-Path $Java21))
    if ($LASTEXITCODE -ne 0) { throw "测试模组构建失败" }
}

$forgeInstance = "forge-1.20.1"
$connectorMods = @($forgeMod, $fabricMod)
if ($connector) { $connectorMods += $connector.FullName }
if ($ffapi) { $connectorMods += $ffapi.FullName }

# 1) Forge 1.20.1：纯加载器（args 文件 + 模块路径）
Invoke-Scenario -Name "forge-1.20.1-boot" -Instance $forgeInstance -Java $Java17 -StopOn "Done ("
# 2) Forge 1.20.1 + JarJar 嵌套库
Invoke-Scenario -Name "forge-1.20.1-jarjar" -Instance $forgeInstance -Java $Java17 -StopOn "[MCLHR-TEST] jarjar-nested ok" -Mods @($forgeMod)
# 3) 信雅互联：Connector + FFAPI + Fabric 模组（JiJ）
if ($connector -and $ffapi) {
    Invoke-Scenario -Name "forge-1.20.1-connector" -Instance $forgeInstance -Java $Java17 -StopOn "[MCLHR-TEST] jij-nested ok" -Mods $connectorMods
    # 4) 同样的组合，但用 agent 应用 classpath / 属性 / opens（命令行只留模块路径）
    Invoke-Scenario -Name "forge-1.20.1-connector-agent" -Instance $forgeInstance -Java $Java17 -StopOn "[MCLHR-TEST] jij-nested ok" -Mods $connectorMods -Agent
} else {
    $results.Add([pscustomobject]@{ Name = "forge-1.20.1-connector"; Status = "SKIP"; Detail = "缺少 Connector 或 FFAPI jar" })
}

# 5) Fabric 26.3：版本 JSON + maven 布局库 + JiJ
Invoke-Scenario -Name "fabric-26.3-jij" -Instance "fabric-26.3" -Java $Java25 `
    -Version "fabric-loader-0.20.1-26.3" -StopOn "[MCLHR-TEST] jij-nested ok" -Mods @($fabricMod)
# 6) Fabric 26.3：agent 模式（命令行没有 -cp）
Invoke-Scenario -Name "fabric-26.3-jij-agent" -Instance "fabric-26.3" -Java $Java25 `
    -Version "fabric-loader-0.20.1-26.3" -StopOn "[MCLHR-TEST] jij-nested ok" -Mods @($fabricMod) -Agent
# 7) Fabric 26.3：驱动模式（mclhr-ld-spi + mclhr-driver-fabric 独立 jar）
if (Test-Path $DriversDir) {
    Invoke-Scenario -Name "fabric-26.3-jij-driver" -Instance "fabric-26.3" -Java $Java25 `
        -Version "fabric-loader-0.20.1-26.3" -StopOn "[MCLHR-TEST] jij-nested ok" -Mods @($fabricMod) -Drivers
} else {
    $results.Add([pscustomobject]@{ Name = "fabric-26.3-jij-driver"; Status = "SKIP"; Detail = "缺少驱动目录: $DriversDir" })
}

# 8) NeoForge 26.3：FancyModLoader + startup 主类
if (-not $SkipNeoForge) {
    Invoke-Scenario -Name "neoforge-26.3-boot" -Instance "neoforge-26.3" -Java $Java25 -StopOn "Done ("
}
# 9) Forge 26.3：shim jar（-jar）
if (-not $SkipForge26) {
    Invoke-Scenario -Name "forge-26.3-shim" -Instance "forge-26.3" -Java $Java25 -StopOn "Done ("
}

# 10) Fabric 26.3：模组放在实例外的目录（fabric.addMods）
if (Test-Path (Join-Path $sharedFabricMods "test-fabric-mod.jar")) {
    Invoke-Scenario -Name "fabric-26.3-moddir-driver" -Instance "fabric-26.3" -Java $Java25 `
        -Version "fabric-loader-0.20.1-26.3" -StopOn "[MCLHR-TEST] jij-nested ok" `
        -Mods @() -ModDirs @($sharedFabricMods) -Drivers
} else {
    $results.Add([pscustomobject]@{ Name = "fabric-26.3-moddir-driver"; Status = "SKIP"; Detail = "缺少 test-fabric-mod.jar" })
}
# 11) NeoForge 26.3：模组放在实例外的目录（fml.modFolders，驱动展开为 jar）
if (-not $SkipNeoForge -and (Test-Path (Join-Path $sharedNeoMods "test-neoforge-mod.jar"))) {
    Invoke-Scenario -Name "neoforge-26.3-moddir-driver" -Instance "neoforge-26.3" -Java $Java25 `
        -StopOn "[MCLHR-TEST] neoforge-mod loaded from external directory" `
        -Mods @() -ModDirs @($sharedNeoMods) -Drivers
} else {
    $detail = if ($SkipNeoForge) { "已按 -SkipNeoForge 跳过" } else { "缺少 test-neoforge-mod.jar" }
    $results.Add([pscustomobject]@{ Name = "neoforge-26.3-moddir-driver"; Status = "SKIP"; Detail = $detail })
}
# 12) Forge 1.20.1：agent 相位 + 驱动（ApplyJvm）
Invoke-Scenario -Name "forge-1.20.1-agent-driver" -Instance $forgeInstance -Java $Java17 -StopOn "Done (" -Agent -Drivers
# 13) Forge 1.20.1：外部目录物化进 mods/（Forge 无 fml.modFolders）
if (Test-Path (Join-Path $sharedForgeMods "test-forge-mod.jar")) {
    Invoke-Scenario -Name "forge-1.20.1-materialize" -Instance $forgeInstance -Java $Java17 `
        -StopOn "[MCLHR-TEST] jarjar-nested ok" -Mods @() -ModDirs @($sharedForgeMods) -Materialize
} else {
    $results.Add([pscustomobject]@{ Name = "forge-1.20.1-materialize"; Status = "SKIP"; Detail = "缺少 test-forge-mod.jar" })
}
# 14) 内置 fallback（--no-drivers）：确认逃生路径仍可用
Invoke-Scenario -Name "forge-1.20.1-builtin" -Instance $forgeInstance -Java $Java17 -StopOn "Done (" -NoDrivers

Write-Host ""
Write-Host "================ mclhr Minecraft 无头验证 ================"
$results | Format-Table -AutoSize | Out-String | Write-Host
$failed = @($results | Where-Object { $_.Status -eq "FAIL" })
$passed = @($results | Where-Object { $_.Status -eq "PASS" })
Write-Host ("通过 {0} / 失败 {1} / 跳过 {2}" -f $passed.Count, $failed.Count, ($results.Count - $passed.Count - $failed.Count))
Write-Host "日志目录: $logDir"
if ($failed.Count -gt 0) { exit 1 }
