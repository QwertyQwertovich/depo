#!/bin/sh
# Сборка релизного APK: ./build.sh [доп. задачи gradle]
cd "$(dirname "$0")" || exit 1
# JDK 17: из JAVA_HOME, иначе из соседнего проекта
[ -n "$JAVA_HOME" ] || export JAVA_HOME="$(cygpath -w "$(ls -d "$PWD"/../../rail-navigator/.tools/jdk-17*)")"
./gradlew "${@:-assembleRelease}" --offline --console=plain -q </dev/null
