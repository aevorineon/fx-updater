param([string]$Job)
# 独立安装助手：Java 已准备并校验事务；只有旧应用退出后才修改安装目录。
# 参数使用每行 Base64 UTF-8 字段，避免路径、中文、引号或 Properties 转义被 shell 再解释。
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $Job
[Environment]::CurrentDirectory=$Job
$p=@{}
Get-Content -LiteralPath (Join-Path $Job 'args.txt') -Encoding UTF8 | ForEach-Object { $k,$v=$_ -split '=',2; $p[$k]=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($v)) }
$target=$p.target; $exe=$p.executable; $backup=$target+'.previous-'+$p.token
if ($p.token -notmatch '^[a-f0-9-]{36}$' -or !(Test-Path -LiteralPath $target) -or !$exe.StartsWith($target+[IO.Path]::DirectorySeparatorChar)) { throw 'Invalid transaction' }
[IO.File]::WriteAllText((Join-Path $Job 'helper-ready'),'ready')
$replaced=$false
$hostExited=$false
# 回滚前终止本次启动的镜像内进程树，不能按进程名称误杀其他安装实例。
function Stop-FailedApplication {
 param([Diagnostics.Process]$RootProcess,[string]$ApplicationRoot,[DateTime]$LaunchedAt)
 # jpackage can launch a second JVM process. Stopping only its outer EXE leaves that JVM alive.
 # Follow this launch's parent chain, and stop only descendants whose executable is in this image.
 $snapshot=@(Get-CimInstance Win32_Process)
 $known=New-Object 'System.Collections.Generic.HashSet[int]'
 $null=$known.Add($RootProcess.Id)
 $owned=New-Object 'System.Collections.Generic.List[object]'
 do {
  $added=$false
  foreach($candidate in $snapshot){
   if(!$known.Contains([int]$candidate.ProcessId) -and $known.Contains([int]$candidate.ParentProcessId)){
    $null=$known.Add([int]$candidate.ProcessId);$added=$true
    if($candidate.ExecutablePath -and $candidate.ExecutablePath.StartsWith($ApplicationRoot+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase) -and $candidate.CreationDate.ToUniversalTime() -ge $LaunchedAt.ToUniversalTime().AddSeconds(-1)){$owned.Add($candidate)}
   }
  }
 }while($added)
 for($n=$owned.Count-1;$n -ge 0;$n--){Stop-Process -Id $owned[$n].ProcessId -ErrorAction SilentlyContinue}
 # 子 JVM 停止后，外层启动器可能同时自行退出；Kill 的拒绝访问也可能只是退出竞态。
 try {
  if(!$RootProcess.HasExited){$RootProcess.Kill();$null=$RootProcess.WaitForExit(10000)}
 } catch {
  # 仅在确认进程已结束时忽略；真正无法结束的活进程仍报错，不能带占用文件继续替换。
  if(!$RootProcess.WaitForExit(1000)){throw}
 }
 foreach($candidate in $owned){
  $remaining=Get-Process -Id $candidate.ProcessId -ErrorAction SilentlyContinue
  if($remaining){$null=$remaining.WaitForExit(10000)}
 }
}
try {
# 等待宿主正常结束，不强杀可能尚未保存业务状态的旧进程。
 for($i=0;$i -lt 240;$i++){if(!(Get-Process -Id ([int]$p.pid) -ErrorAction SilentlyContinue)){break};Start-Sleep -Milliseconds 500}
 if(Get-Process -Id ([int]$p.pid) -ErrorAction SilentlyContinue){throw 'Host did not exit'}
 $hostExited=$true
 # 镜像事务：旧进程退出 → 复制可保留数据 → 同盘备份/切换。
 if($p.type -eq 'app-image') {
  for($j=0;$j -lt [int]$p['preserve.count'];$j++){
   $relative=$p['preserve.'+$j];$source=Join-Path $target $relative;$destination=Join-Path $p.staged $relative
   if(Test-Path -LiteralPath $source){
    if((Get-Item -LiteralPath $source).Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Linked user data must be outside application image'}
    if(Get-ChildItem -LiteralPath $source -Recurse -Force | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }){throw 'Linked user data is unsupported'}
    if(Test-Path -LiteralPath $source -PathType Container){
     $null=New-Item -ItemType Directory -Force -Path $destination
     Get-ChildItem -LiteralPath $source -Force | ForEach-Object {Copy-Item -LiteralPath $_.FullName -Destination $destination -Recurse -Force}
    }else{$null=New-Item -ItemType Directory -Force -Path ([IO.Path]::GetDirectoryName($destination));Copy-Item -LiteralPath $source -Destination $destination -Force}
   }
  }

  for($i=0;$i -lt 20;$i++){try {Move-Item -LiteralPath $target -Destination $backup;break}catch{if($i -eq 19){throw};Start-Sleep -Milliseconds 500}}
  try {Move-Item -LiteralPath $p.staged -Destination $target;$replaced=$true}catch{Move-Item -LiteralPath $backup -Destination $target;throw}
 } else {
  $command=$p['arg.0'];$arguments=@();for($i=1;$i -lt [int]$p.argc;$i++){$arguments+= $p['arg.'+$i]}
  # ShellExecute supports the installer's native elevation manifest. Quote Windows argv,
  # then wait for the actual installer rather than reporting process launch as success.
  $quoted=@($arguments | ForEach-Object {
   '"'+[regex]::Replace([regex]::Replace($_,'(\\*)"','$1$1\"'),'(\\+)$','$1$1')+'"'
  })
  $start=New-Object System.Diagnostics.ProcessStartInfo
  $start.FileName=$command
  $start.Arguments=($quoted -join ' ')
  $start.UseShellExecute=$true
  $native=[Diagnostics.Process]::Start($start)
  $native.WaitForExit()
  $code=$native.ExitCode
  if($code -notin @(0,3010,1641)){throw "Installer failed: $code"}
  if($code -in @(3010,1641)){[IO.File]::WriteAllText((Join-Path $Job 'reboot-required'),[string]$code);exit 0}
 }
 # 新应用必须在业务初始化成功后通过 init 写 ready，进程创建成功不等于升级完成。
 $env:FX_UPDATER_JOB=$Job
 $childStarted=Get-Date
 $child=Start-Process -FilePath $exe -WorkingDirectory $target -WindowStyle Normal -PassThru
 [IO.File]::WriteAllText((Join-Path $Job 'child.pid'),[string]$child.Id)
 $ready=Join-Path $Job 'ready'
 for($i=0;$i -lt (2*[int]$p.timeout);$i++){if((Test-Path -LiteralPath $ready) -and [IO.File]::ReadAllText($ready) -eq $p.version){[IO.File]::WriteAllText((Join-Path $Job 'installed'),$p.version);exit 0};Start-Sleep -Milliseconds 500}
 throw 'New application did not acknowledge startup'
} catch {
 # 镜像失败恢复旧目录；原生安装的系统事务由安装器负责。保留失败现场和日志。
 $reason=[string]$_
 # 无论镜像或原生安装，启动确认失败时都先终止本次启动的进程，防止重复实例。
 if($child){Stop-FailedApplication $child $target $childStarted;Start-Sleep -Milliseconds 300}
 if($replaced){
  Move-Item -LiteralPath $target -Destination ($target+'.failed-'+$p.token)
  Move-Item -LiteralPath $backup -Destination $target
 }
 Remove-Item Env:FX_UPDATER_JOB -ErrorAction SilentlyContinue
 if($hostExited -and ($replaced -or !$child) -and (Test-Path -LiteralPath $exe)){$restored=Start-Process -FilePath $exe -WorkingDirectory $target -WindowStyle Normal -PassThru;[IO.File]::WriteAllText((Join-Path $Job 'rollback.pid'),[string]$restored.Id)}
 [IO.File]::WriteAllText((Join-Path $Job 'failed'),$reason)
 throw
}
