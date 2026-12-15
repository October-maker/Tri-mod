# Tri 模组构建脚本：自动维护全局编译 id，编译 TriTerm 并打包部署。
# 用法：powershell -ExecutionPolicy Bypass -File tools\build-mod.ps1 [-NoDeploy]
param(
    [switch]$NoDeploy
)

$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Day19\Tri'
$jdk = 'C:\Users\Day19\.jdks\jdk-21.0.9\bin'
$arc = 'C:\Users\Day19\.gradle\caches\modules-2\files-2.1\com.github.Anuken.Arc\arc-core\v160.7\3d9b6d454b47985d79701d61553d18dd7b3c10\arc-core-v160.7.jar'
$core = 'C:\Users\Day19\.gradle\caches\modules-2\files-2.1\com.github.Anuken.Mindustry\core\v160.7\d1d04e736d21759b8e1328c316f2d270457943b9\core-v160.7.jar'
$idFile = Join-Path $root 'build-id.txt'
$stage = Join-Path $root 'build\jar-stage'
$outJar = Join-Path $root 'build\libs\TriDesktop.jar'
$modsJar = 'C:\Users\Day19\AppData\Roaming\Mindustry\mods\TriDesktop.jar'

if (Test-Path $idFile) {
    $buildId = [int](Get-Content $idFile -Raw).Trim()
} else {
    $buildId = 0
}

# 从 mod.hjson 读取版本号
$versionLine = Select-String -Path (Join-Path $root 'mod.hjson') -Pattern '^\s*version:\s*(.+)$' | Select-Object -First 1
$version = if ($versionLine) { $versionLine.Matches[0].Groups[1].Value.Trim() } else { '0.0.0' }

$buildInfo = @"
package triangle.black.TriTerm;

/** 构建信息：由 tools/build-mod.ps1 在每次编译前自动生成，请勿手改。 */
public final class BuildInfo{

    public static final String TERM_VERSION = "1.4.0";

    public static final String MOD_VERSION = "$version";

    public static final int BUILD_ID = $buildId;

    private BuildInfo(){}
}
"@
Set-Content -Path (Join-Path $root 'src\triangle\black\TriTerm\BuildInfo.java') -Value $buildInfo -Encoding UTF8

$sources = Get-ChildItem (Join-Path $root 'src\triangle\black\TriTerm') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$classes = Join-Path $root 'build\classes\java\main'
New-Item -ItemType Directory -Force -Path $classes | Out-Null

# 清掉旧的 TriTerm class（含已删除内部类），避免残留进 jar。
$termClasses = Join-Path $classes 'triangle\black\TriTerm'
if (Test-Path $termClasses) { Remove-Item $termClasses -Recurse -Force }

& "$jdk\javac.exe" -encoding UTF-8 -nowarn -cp "$classes;$arc;$core" -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw "javac failed with $LASTEXITCODE" }

# 只覆盖 TriTerm 的 class，保留 stage 里其余模组内容；先删 stage 旧目录避免残留。
$dst = Join-Path $stage 'triangle\black\TriTerm'
if (Test-Path $dst) { Remove-Item $dst -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $dst 'command') | Out-Null
Copy-Item (Join-Path $classes 'triangle\black\TriTerm\*.class') $dst -Force
Copy-Item (Join-Path $classes 'triangle\black\TriTerm\command\*.class') (Join-Path $dst 'command') -Force

& "$jdk\jar.exe" cfm $outJar (Join-Path $stage 'META-INF\MANIFEST.MF') -C $stage .
if ($LASTEXITCODE -ne 0) { throw "jar failed with $LASTEXITCODE" }

if (-not $NoDeploy) {
    Copy-Item $outJar $modsJar -Force
}

# 只有构建成功才推进计数
Set-Content -Path $idFile -Value ($buildId + 1) -Encoding ASCII
Write-Host "built Tri $version build $buildId"