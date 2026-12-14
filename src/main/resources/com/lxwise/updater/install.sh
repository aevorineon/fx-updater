#!/bin/sh
# macOS/Linux 独立助手。参数从 Base64 字段读取，不使用 eval；命令参数始终独立引用。
set -eu
job=$1
cd "$job"
# macOS 的 base64 使用 -D，GNU/Linux 使用 -d；输出原始 UTF-8 字段。
get() {
 value=$(sed -n "s/^$1=//p" "$job/args.txt")
 if [ "$(uname)" = Darwin ]; then printf '%s' "$value" | base64 -D; else printf '%s' "$value" | base64 -d; fi
}
target=$(get target); exe=$(get executable); token=$(get token); old_pid=$(get pid); type=$(get type); version=$(get version)
case "$token" in *[!a-f0-9-]*|'') exit 2;; esac
backup="$target.previous-$token"
replaced=0
new_pid=''
mount=''
# EXIT trap 只在旧进程已退出后启用；失败先卸载 DMG，再恢复镜像并启动旧入口。
rollback() {
 trap - EXIT
 if [ -n "$mount" ]; then /usr/bin/hdiutil detach "$mount" 2>/dev/null || true; fi
 printf '%s\n' 'Installation failed; see install.log' > "$job/failed"
 # 原生安装同样终止未确认的启动进程；没有可恢复旧目录时不重复打开同一失败版本。
 if [ -n "$new_pid" ]; then kill "$new_pid" 2>/dev/null || true; sleep 1; fi
 if [ "$replaced" = 1 ]; then
  mv "$target" "$target.failed-$token" && mv "$backup" "$target"
 fi
 unset FX_UPDATER_JOB
 if { [ "$replaced" = 1 ] || [ -z "$new_pid" ]; } && [ -x "$exe" ]; then (cd "$target"; exec "$exe") & fi
 exit 1
}
printf ready > "$job/helper-ready"
# 等待旧进程自行释放资源，不在仍运行时覆盖它的文件。
i=0
while kill -0 "$old_pid" 2>/dev/null; do i=$((i+1)); [ "$i" -lt 240 ] || exit 3; sleep .5; done
trap rollback EXIT
# 镜像保存数据需在旧版退出之后；原生包的数据迁移与权限由安装器处理。
if [ "$type" = app-image ]; then
 staged=$(get staged);j=0;preserve_count=$(get preserve.count)
 while [ "$j" -lt "$preserve_count" ]; do
  relative=$(get preserve.$j);source="$target/$relative";destination="$staged/$relative"
  if [ -e "$source" ]; then
   [ -z "$(find "$source" -type l -print)" ] || exit 7
   if [ -d "$source" ]; then mkdir -p "$destination";cp -pR "$source/." "$destination/";else mkdir -p "$(dirname "$destination")";cp -p "$source" "$destination";fi
  fi
  j=$((j+1))
 done
 mv "$target" "$backup"
 if ! mv "$(get staged)" "$target"; then mv "$backup" "$target"; exit 4; fi
 replaced=1
elif [ "$type" = dmg ]; then
 mount="$job/mount";mkdir "$mount"
 /usr/bin/hdiutil attach "$(get archive)" -nobrowse -readonly -mountpoint "$mount"
 app=''; count=0
 for candidate in "$mount"/*.app; do if [ -d "$candidate" ]; then app=$candidate;count=$((count+1));fi;done
 [ "$count" = 1 ] || exit 5
 stage="$target.staged-$token"
 /usr/bin/ditto "$app" "$stage"
 /usr/bin/hdiutil detach "$mount"
 mount=''
 mv "$target" "$backup"
 if ! mv "$stage" "$target"; then mv "$backup" "$target";exit 4;fi
 replaced=1
else
 argc=$(get argc);set --;i=0
 while [ "$i" -lt "$argc" ]; do set -- "$@" "$(get arg.$i)";i=$((i+1));done
 "$@"
fi
# 新版使用安装目录作为工作目录，并通过 init 写健康回执，未确认前保留旧版备份。
export FX_UPDATER_JOB="$job"
(cd "$target"; exec "$exe") &
new_pid=$!
printf '%s' "$new_pid" > "$job/child.pid"
i=0
while [ "$i" -lt $((2*$(get timeout))) ]; do
 if [ -f "$job/ready" ] && [ "$(cat "$job/ready")" = "$version" ]; then printf '%s' "$version" > "$job/installed";trap - EXIT;exit 0;fi
 i=$((i+1));sleep .5
done
exit 6
