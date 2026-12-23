# Telemetry · Телеметрия

Everything an Android phone knows about itself and its surroundings: GPS and satellites, cells and Wi-Fi, motion sensors, temperatures and load, with recording to files. The data stays on the phone.

<img src="https://qwertyqwertovich.github.io/depo/shots/telemetry/en-1.webp" width="220" alt="Screenshot 1"> <img src="https://qwertyqwertovich.github.io/depo/shots/telemetry/en-2.webp" width="220" alt="Screenshot 2"> <img src="https://qwertyqwertovich.github.io/depo/shots/telemetry/en-3.webp" width="220" alt="Screenshot 3"> 

**[Download APK](https://qwertyqwertovich.github.io/depo/telemetry/)** · Android 12+ · English and Russian

## Features
- Records to CSV, GPX and KML, even with the screen off
- Inclinometer, compass, sound meter, vibration, metal detector, light meter
- Averaged precise coordinates and a path without GPS
- CPU and GPU load, temperatures, battery

## Files and building
- Recordings are in `Android/data/de.telemetry/files/records/<date>/`: `samples.csv` (main table), `satellites.csv`, `cells.csv`, `temperatures.csv`, optionally `sensors.csv`, `nmea.txt`, `gnss_raw.csv`.
- A column in `samples.csv` and its chart are added with one line in `Columns.kt`.
- CPU load is derived from core idle time (`cpuidle`), because apps cannot read `/proc/stat`.
- If the phone hides its temperatures: `adb shell pm grant de.telemetry android.permission.DUMP`.
- Build with JDK 17: `./gradlew assembleRelease`. Tests, build and install over adb: `./dev.sh`.

## По-русски
Всё, что телефон знает о себе и о мире вокруг: спутники, сеть, датчики, температуры и нагрузка, с записью в CSV, GPX и KML. Данные остаются на телефоне.

- Записи: `Android/data/de.telemetry/files/records/<дата>/`, основная таблица `samples.csv`.
- Столбец в `samples.csv` и график к нему добавляются одной строкой в `Columns.kt`.
- Если телефон не отдаёт температуры: `adb shell pm grant de.telemetry android.permission.DUMP`.
- Быстрый цикл с тестами и установкой по adb: `./dev.sh`, полная сборка с lint: `./build.sh`.
