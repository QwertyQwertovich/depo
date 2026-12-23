#!/bin/bash
# Копирует исходники приложений из соседних рабочих папок в apps/ (правки делаются там, здесь копия для GitHub)
cd "$(dirname "$0")/../.." || exit 1
for p in telemetry:telemetry elapsed-timer:otschet perron:perron; do
  s=${p%%:*}; d=depo/apps/${p##*:}
  [ -d "$s/app" ] || { echo "нет папки $s"; exit 1; }
  rm -rf "$d"; mkdir -p "$d"
  tar -C "$s" --exclude=build --exclude=.gradle --exclude=.kotlin --exclude=.git --exclude=.claude --exclude=.idea \
    --exclude=local.properties --exclude='*.apk' --exclude='*.log' --exclude='*.jks' --exclude='*.keystore' -cf - . | tar -C "$d" -xf -
done
