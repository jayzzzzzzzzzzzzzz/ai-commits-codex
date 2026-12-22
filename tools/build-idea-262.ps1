#requires -Version 7.2
# Rebuild the v2.20.1.3 Windows patch using the bundled Kotlin compiler in IDEA 2026.2.
# Only the modified Kotlin sources are compiled here. Use Gradle for a full source build.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$IdeaHome,
    [Parameter(Mandatory)][string]$BasePluginZip
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$idea = (Resolve-Path -LiteralPath $IdeaHome).ProviderPath
$base = (Resolve-Path -LiteralPath $BasePluginZip).ProviderPath
$src = "$root\src\main\kotlin\com\github\blarc\ai\commits\intellij\plugin"
$klib = "$idea\plugins\Kotlin\kotlinc\lib"
$java = "$idea\jbr\bin\java.exe"
$version = '2.20.1.3'
$mainName = 'ai-commits-intellij-plugin-2.20.1.jar'
if (!(Test-Path -LiteralPath $java) -or !(Test-Path -LiteralPath "$klib\kotlin-compiler.jar")) {
    throw 'Expected the bundled runtime and Kotlin compiler in IntelliJ IDEA 2026.2 for Windows.'
}
$info = Get-Content -LiteralPath "$idea\product-info.json" -Raw | ConvertFrom-Json
if ($info.buildNumber -notmatch '^262\.' -or [int]$info.buildNumber.Split('.')[1] -lt 13037) {
    throw 'This patch is for IDEA build 262.13037 through 262.* only.'
}
# The upstream GitHub release and Marketplace ZIP have identical main JARs.
$allowed = @(
    'B9E5031938524070CC27A464B6A40AAED6D5582F8253FD68DF8D2DBAEB3986C1',
    '8B17A5F6C63C0316F6C2E261217A2CCA4CD2B2CA26B8680B54526FD1CC46D28F'
)
if ((Get-FileHash -LiteralPath $base -Algorithm SHA256).Hash -notin $allowed) {
    throw 'Unexpected ZIP. Supply the original, unmodified AI Commits v2.20.1 release.'
}
$work = Join-Path "$root\build\local-262" ([Guid]::NewGuid().ToString('N'))
$pluginRoot = "$work\ai-commits-intellij-plugin"
$jar = "$pluginRoot\lib\$mainName"
$classesDir = "$work\classes"
[IO.Compression.ZipFile]::ExtractToDirectory($base, $work)
if ((Get-FileHash -LiteralPath $jar).Hash -ne 'FC951DAAC53CEADB446E37BA0EE99A0A165F68A75167C2940AD5E933F2B1A963') {
    throw 'Unexpected base JAR.'
}

$jars=Get-ChildItem "$pluginRoot\lib\*.jar","$idea\lib\*.jar","$idea\plugins\vcs-git\lib\*.jar"
$classpath=($jars.FullName -join ';')+";$klib\kotlin-stdlib.jar"
$files=Get-ChildItem -Path "$src\settings\clients\openAi\*.kt","$src\settings\clients\LlmClientService.kt","$src\settings\clients\LlmClientConfiguration.kt","$src\settings\AppSettings2.kt","$src\settings\AppSettings.kt","$src\settings\ProjectSettings.kt","$src\AICommitsUtils.kt"
$files+=Get-ChildItem "$src\settings\clients\codexCli\*.kt","$src\settings\clients\LlmCliClientService.kt"
$files+=Get-ChildItem "$src\AICommitSplitButtonAction.kt","$src\AICommitsCheckingHandlerFactory.kt"

$argsFile="$work\compile.args"
$opts=@('-no-stdlib','-no-reflect','-jvm-target','21','-classpath',$classpath,'-d',$classesDir,'-module-name','aicommits_cn')+$files.FullName
$opts | ForEach-Object { '"'+$_.Replace('\','/')+'"' } | Set-Content $argsFile -Encoding utf8NoBOM
& $java --sun-misc-unsafe-memory-access=allow -Xmx1600m -cp "$klib\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "@$argsFile"
if ($LASTEXITCODE) {throw "Compiler failed: $LASTEXITCODE"}

$z=[IO.Compression.ZipFile]::Open($jar,[IO.Compression.ZipArchiveMode]::Update)
try {
  $classRoot="$classesDir\"
  $classes=Get-ChildItem $classRoot -Recurse -Filter '*.class'
  $classesToReplace=$classes | ForEach-Object {$_.FullName.Substring($classRoot.Length).Replace('\','/').Split('$')[0] -replace '\.class$',''} | Sort-Object -Unique
  if ($classesToReplace.Count -lt 10 -or !($classesToReplace -match 'OpenAiApi$')) {throw 'Missing compiled classes'}
  foreach($e in @($z.Entries)) {
    if($e.Name.EndsWith('.class') -and $classesToReplace -ccontains ($e.FullName.Split('$')[0] -replace '\.class$','')) { $e.Delete() }
  }
  foreach($c in $classes){
    $entry=$c.FullName.Substring($classRoot.Length).Replace('\','/')
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z,$c.FullName,$entry) | Out-Null
  }
  $e=$z.GetEntry('META-INF/plugin.xml')
  $s=[IO.StreamReader]::new($e.Open()); $xml=$s.ReadToEnd(); $s.Dispose(); $e.Delete()
  $xml=$xml.Replace('<version>2.20.1</version>',"<version>$version</version>").Replace('<idea-version since-build="253" />','<idea-version since-build="262.13037" until-build="262.*" />')
  $xml=$xml -replace '(?s)<change-notes>.+?</change-notes>','<change-notes><![CDATA[<p>本地修复版 · 自动定位 Codex CLI，动态读取模型，支持在当前登录下生成中文提交信息。保留 OpenAI API 模型获取功能。</p>]]></change-notes>'
  [xml]$validated=$xml
  if ($validated.'idea-plugin'.version -ne $version -or $validated.'idea-plugin'.'idea-version'.'until-build' -ne '262.*') {throw 'Wrong plugin descriptor'}
  $s=[IO.StreamWriter]::new($z.CreateEntry('META-INF/plugin.xml').Open(),[Text.UTF8Encoding]::new($false)); $s.Write($xml); $s.Dispose()
  # Match the Windows package regardless of Git's checkout line endings.
  $license = [IO.File]::ReadAllText("$root\LICENSE").ReplaceLineEndings([Environment]::NewLine)
  $writer = [IO.StreamWriter]::new($z.CreateEntry('META-INF/LICENSE-AI-Commits.txt').Open(),[Text.UTF8Encoding]::new($false))
  try { $writer.Write($license) } finally { $writer.Dispose() }
} finally {$z.Dispose()}
"Built $version with $($classes.Count) classes"

$pkg="$work\AI-Commits-$version-zh.zip"
$z=[IO.Compression.ZipFile]::Open($pkg,[IO.Compression.ZipArchiveMode]::Create)
try {
  foreach($file in Get-ChildItem "$pluginRoot\lib" -File -Filter '*.jar') {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z,$file.FullName,"ai-commits-intellij-plugin/lib/$($file.Name)",[IO.Compression.CompressionLevel]::Fastest) | Out-Null
  }
} finally {$z.Dispose()}
Write-Output $pkg
