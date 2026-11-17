# 构建 mclhr 的无头验证模组（不依赖 ForgeGradle / Fabric Loom）。
#
# 产物：
#   <Root>/build/test-fabric-mod.jar    Fabric 模组 + JiJ 嵌套 mod
#   <Root>/build/test-forge-mod.jar     Forge 模组 + JarJar 嵌套库
#   <Root>/build/test-neoforge-mod.jar  NeoForge 模组（需要 JDK 25 编译）
#
# 依赖（来自测试目录）：
#   <Root>/downloads/fabric-libs/fabric-loader-*.jar   （ModInitializer）
#   <Root>/installs/forge-1.20.1/libraries/.../javafmllanguage-*.jar （@Mod 注解）
#   <Root>/installs/neoforge-26.3/libraries/net/neoforged/...       （@Mod 注解，Java 25）
#
# 源码：本仓库 testmods/（fabric / forge / neoforge）
param(
    [string]$Root = "K:\MCLHR-MC-TEST",
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$Java25Home = ""
)

$ErrorActionPreference = "Stop"
if (-not $JavaHome) { throw "需要 -JavaHome 或 JAVA_HOME（JDK 17+）" }
$javac = Join-Path $JavaHome "bin\javac.exe"
$jarTool = Join-Path $JavaHome "bin\jar.exe"
if (-not (Test-Path $javac)) { throw "找不到 javac: $javac" }

$src = Join-Path (Split-Path $PSScriptRoot) "testmods"
$out = Join-Path $Root "build"
$tmp = Join-Path $out "tmp"
New-Item -ItemType Directory -Force $out, $tmp | Out-Null

$fabricLoader = Get-ChildItem (Join-Path $Root "downloads/fabric-libs") -Filter "fabric-loader-*.jar" -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $fabricLoader) { throw "找不到 fabric-loader jar（<Root>/downloads/fabric-libs）" }

$javaLanguage = Get-ChildItem (Join-Path $Root "installs/forge-1.20.1/libraries/net/minecraftforge/javafmllanguage") -Recurse -Filter "*.jar" -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $javaLanguage) { throw "找不到 javafmllanguage jar（需要先安装 Forge 1.20.1 服务端）" }

function New-Jar([string]$target, [string]$directory) {
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    & $jarTool --create --file $target -C $directory .
    if ($LASTEXITCODE -ne 0) { throw "jar 失败: $target" }
}

# ---------------- Fabric ----------------
$fabricMain = Join-Path $tmp "fabric-main"
$fabricNested = Join-Path $tmp "fabric-nested"
Remove-Item $fabricMain, $fabricNested -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $fabricMain, "$fabricMain/META-INF/jars", $fabricNested | Out-Null

& $javac --release 17 -encoding UTF-8 -cp $fabricLoader.FullName -d $fabricMain `
    (Join-Path $src "fabric/com/mclhrtest/TestMod.java")
if ($LASTEXITCODE -ne 0) { throw "javac fabric main 失败" }
& $javac --release 17 -encoding UTF-8 -d $fabricNested `
    (Join-Path $src "fabric/com/mclhrtest/nested/NestedLib.java")
if ($LASTEXITCODE -ne 0) { throw "javac fabric nested 失败" }

Copy-Item (Join-Path $src "fabric/fabric.mod.json") $fabricMain -Force
Copy-Item (Join-Path $src "fabric/nested.fabric.mod.json") (Join-Path $fabricNested "fabric.mod.json") -Force

New-Jar (Join-Path $fabricMain "META-INF/jars/nested.jar") $fabricNested
New-Jar (Join-Path $out "test-fabric-mod.jar") $fabricMain

# ---------------- Forge ----------------
$forgeMain = Join-Path $tmp "forge-main"
$forgeNested = Join-Path $tmp "forge-nested"
Remove-Item $forgeMain, $forgeNested -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $forgeMain, "$forgeMain/META-INF/jarjar", $forgeNested | Out-Null

& $javac --release 17 -encoding UTF-8 -cp $javaLanguage.FullName -d $forgeMain `
    (Join-Path $src "forge/com/mclhrtest/forge/TestForgeMod.java")
if ($LASTEXITCODE -ne 0) { throw "javac forge main 失败" }
& $javac --release 17 -encoding UTF-8 -d $forgeNested `
    (Join-Path $src "forge/com/mclhrtest/forge/nested/NestedForgeLib.java")
if ($LASTEXITCODE -ne 0) { throw "javac forge nested 失败" }

Copy-Item (Join-Path $src "forge/META-INF/mods.toml") (Join-Path $forgeMain "META-INF/mods.toml") -Force
Copy-Item (Join-Path $src "forge/META-INF/jarjar/metadata.json") (Join-Path $forgeMain "META-INF/jarjar/metadata.json") -Force

New-Jar (Join-Path $forgeMain "META-INF/jarjar/nestedforge-1.0.0.jar") $forgeNested
New-Jar (Join-Path $out "test-forge-mod.jar") $forgeMain

# ---------------- NeoForge（Java 25） ----------------
$neoforgeLibs = Join-Path $Root "installs/neoforge-26.3/libraries"
$neoforgeLoader = Get-ChildItem (Join-Path $neoforgeLibs "net/neoforged/fancymodloader/loader") -Recurse -Filter "loader-*.jar" -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $neoforgeLoader) {
    Write-Host "跳过 NeoForge 模组：未安装 NeoForge 26.3"
} else {
    if (-not $Java25Home) {
        $candidate = Get-ChildItem "C:\Program Files\Microsoft" -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like "jdk-25*" } | Sort-Object Name -Descending | Select-Object -First 1
        if ($candidate) { $Java25Home = $candidate.FullName }
    }
    if (-not $Java25Home -or -not (Test-Path (Join-Path $Java25Home "bin\javac.exe"))) {
        throw "NeoForge 26.3 的类需要 Java 25 编译（-Java25Home）"
    }
    $javac25 = Join-Path $Java25Home "bin\javac.exe"
    $jar25 = Join-Path $Java25Home "bin\jar.exe"
    $neoforgeUniversal = Get-ChildItem (Join-Path $neoforgeLibs "net/neoforged/neoforge") -Recurse -Filter "*-universal.jar" |
        Select-Object -First 1
    $neoforgeApi = Get-ChildItem (Join-Path $neoforgeLibs "net/neoforged/mergetool") -Recurse -Filter "*-api.jar" |
        Select-Object -First 1
    $neoforgeMain = Join-Path $tmp "neoforge-main"
    Remove-Item $neoforgeMain -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force $neoforgeMain | Out-Null
    & $javac25 --release 25 -encoding UTF-8 `
        -cp "$($neoforgeLoader.FullName);$($neoforgeUniversal.FullName);$($neoforgeApi.FullName)" `
        -d $neoforgeMain (Join-Path $src "neoforge/src/mclhrtest/neoforge/NeoForgeTestMod.java")
    if ($LASTEXITCODE -ne 0) { throw "javac neoforge 失败" }
    Copy-Item (Join-Path $src "neoforge/resources/*") $neoforgeMain -Recurse -Force
    New-Jar (Join-Path $out "test-neoforge-mod.jar") $neoforgeMain
    $neoforgeBuilt = $true
}

Write-Host "已生成:"
Write-Host "  $(Join-Path $out 'test-fabric-mod.jar')"
Write-Host "  $(Join-Path $out 'test-forge-mod.jar')"
if ($neoforgeBuilt) {
    Write-Host "  $(Join-Path $out 'test-neoforge-mod.jar')"
}
