# Perron · Перрон

An Android launcher without the clutter.

<img src="https://qwertyqwertovich.github.io/depo/shots/perron/en-1.webp" width="220" alt="Screenshot 1"> <img src="https://qwertyqwertovich.github.io/depo/shots/perron/en-2.webp" width="220" alt="Screenshot 2"> 

**[Download APK](https://qwertyqwertovich.github.io/depo/perron/)** · Android 10+ · English and Russian

- One grid for apps and widgets
- Swipe up for all apps in alphabetical order, with search and a letter column
- Swipe left for apps sorted by number of launches, or by time spent in them
- Themes, including Neon with glowing animated icons and live wallpapers
- Swipe right for speed with a graph, weather and departures from stops you choose
- Power saving switch: stops moving light, live wallpapers and GPS
- Adjustable grid size and labels
- Optional lock screen of its own, off by default. It is a cover and does not replace the system lock

Location is used only on the speed and weather screen and is optional. Weather comes from Open-Meteo (rounded coordinates are sent), departures from Transitous.

To make it the home screen: Android settings → Default apps → Home app. Build with JDK 17: `./gradlew assembleRelease`.

## По-русски
Лаунчер без лишнего: одна сетка для приложений и виджетов, вверх все приложения по алфавиту с поиском, влево приложения по числу запусков или времени в них, вправо скорость с графиком, погода и табло выбранных остановок. Есть темы, в том числе «Неон» с переливающимися значками и живыми обоями, и режим энергосбережения. Местоположение нужно только для скорости и погоды, его можно не давать; в Open-Meteo уходят округлённые координаты. Размер сетки и подписи настраиваются. Свой экран блокировки по умолчанию выключен.
