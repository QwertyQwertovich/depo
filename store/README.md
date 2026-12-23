# Depo store · Магазин «Депо»

The Android app (`de.depo`, Android 8+) behind [Depo](https://qwertyqwertovich.github.io/depo/). Kotlin and Jetpack Compose.

<img src="https://qwertyqwertovich.github.io/depo/shots/depo/en-1.webp" width="220" alt="Screenshot 1"> <img src="https://qwertyqwertovich.github.io/depo/shots/depo/en-2.webp" width="220" alt="Screenshot 2"> 

- The list comes from [`catalog.json`](../catalog.json): a copy is built into the APK, and the one on `main` is used when its `rev` is higher.
- Versions come from GitHub releases. Before installing, the store checks the file's SHA-256, package name and signing certificate.
- Android itself asks before every installation from the store.
- Build with JDK 17: `./gradlew assembleRelease`, tests: `./gradlew testReleaseUnitTest`.

## По-русски
Список берётся из `catalog.json`, версии из релизов на GitHub. Перед установкой сверяются контрольная сумма, имя пакета и подпись. Сборка: `./build.sh`.
