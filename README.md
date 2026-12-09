# Аид ТВ

Главный экран для телевизора на Android TV: приложения (Netflix, YouTube…), а сверху —
голосовой ассистент [Аид](https://github.com/noragami90/AID): его ответы видны на экране
и поверх любого приложения. Дальше — kino.pub, Plex и IPTV в одном каталоге
(см. [PLAN.md](PLAN.md)).

## Установка

1. Скачайте `aidtv.apk` из релиза [latest](https://github.com/noragami90/aid-tv/releases/tag/latest).
2. На телевизоре включите режим разработчика и «Отладку по сети», затем с компьютера:
   ```
   adb connect <ip-телевизора>:5555
   adb install -r aidtv.apk
   adb shell appops set com.noragami.aidtv SYSTEM_ALERT_WINDOW allow
   ```
3. Нажмите Home и выберите «Аид ТВ» главным экраном.
4. В настройках приложения укажите адрес Аида (по умолчанию `192.168.88.54:8081`).

Как вернуть штатный экран: удалить приложение (`adb uninstall com.noragami.aidtv`).

## Сборка

APK собирает GitHub Actions на каждый push в `main`. Локально — Android Studio
или `gradle assembleRelease` (JDK 17, Android SDK 35).
