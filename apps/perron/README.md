# Perron · Перрон

An Android launcher without the clutter.

<img src="https://qwertyqwertovich.github.io/depo/shots/perron/en-1.webp" width="220" alt="Screenshot 1"> <img src="https://qwertyqwertovich.github.io/depo/shots/perron/en-2.webp" width="220" alt="Screenshot 2"> 

**[Download APK](https://qwertyqwertovich.github.io/depo/perron/)** · Android 10+ · English and Russian

- One grid for apps and widgets
- Swipe up for all apps in alphabetical order, with search and a letter column
- Swipe left for apps sorted by number of launches, or by time spent in them
- Themes, including Neon with glowing animated icons and live wallpapers
- Swipe right for weather and departures from stops you choose: by kind of transport or direction, one row per line if you like, in several sets behind buttons of your own
- The next connections between two stops, with departure, arrival and changes
- Swipe right again for speed, a noise meter and power saving
- Swipe left twice for a counter of the time since you tapped Start, with alerts and history (the Elapsed app as a page)
- Power saving switch: stops moving light, live wallpapers, GPS and the microphone
- Adjustable grid size and labels
- Optional lock screen of its own, off by default. It is a cover and does not replace the system lock

Location is used only for speed and weather, the microphone only while the noise meter is on the screen; both are optional and no sound is recorded. Weather comes from Open-Meteo (rounded coordinates are sent), departures from Transitous (rounded coordinates are sent for the stops nearby).

To make it the home screen: Android settings → Default apps → Home app. Build with JDK 17: `./gradlew assembleRelease`.

## По-русски
Лаунчер без лишнего: одна сетка для приложений и виджетов, вверх все приложения по алфавиту с поиском, влево приложения по числу запусков или времени в них, вправо погода, табло выбранных остановок и маршруты между двумя остановками. Второй свайп вправо открывает скорость, шумомер и энергосбережение, второй свайп влево отсчёт времени с сигналами и историей. Есть темы, в том числе «Неон» с переливающимися значками и живыми обоями, и режим энергосбережения. Микрофон работает, только пока открыт шумомер, звук не записывается. Местоположение нужно только для скорости и погоды, его можно не давать; в Open-Meteo и Transitous уходят округлённые координаты. Размер сетки и подписи настраиваются. Свой экран блокировки по умолчанию выключен.
