# PulseSync — Linux GNOME клиент

Этот модуль подключает рабочий стол Linux (GNOME + PipeWire/PulseAudio + MPRIS2) к общей связке **Android-телефон + часы Wear OS** через тот же **Google-аккаунт** и облачную базу Firebase Firestore.

## Почему не напрямую через GNOME Online Accounts (GOA)

Встроенная служба *GNOME Online Accounts* выдаёт OAuth-токены только со скоупами для Почты, Календаря, Диска и Контактов Google и не даёт сторонним процессам доступ к Firebase.  
Поэтому `pulsesync_daemon.py`:
- проверяет привязанный Google-аккаунт в GNOME Online Accounts (чтобы подсказать `login_hint`),
- выполняет стандартный вход в **тот же Google-аккаунт** и получает реальный токен Firebase Auth (`request.auth.uid == userId`),
- не требует тяжёлых сторонних библиотек Python (использует только стандартную библиотеку Python 3 + системные утилиты `playerctl`, `notify-send`, `wpctl`/`pactl`, `pw-play`/`paplay`).

## Установка зависимостей в Linux

- **Fedora**:
  ```bash
  sudo dnf install -y python3 playerctl libnotify pipewire-utils
  ```
- **Ubuntu / Debian**:
  ```bash
  sudo apt install -y python3 playerctl libnotify-bin pulseaudio-utils
  ```
- **Arch Linux**:
  ```bash
  sudo pacman -S --needed python playerctl libnotify pipewire-pulse
  ```

## Настройка и запуск

1. Создайте OAuth 2.0 Client ID типа **Desktop app** в том же проекте Google Cloud (`gen-lang-client-0774690061` -> *APIs & Services -> Credentials*) и добавьте его в `~/.config/pulsesync/config.json` (если ещё не настроен экран согласия OAuth, выберите *External* и добавьте свой email в *Test users*).
2. Запустите установщик из корня репозитория:
   ```bash
   chmod +x linux/install.sh
   ./linux/install.sh
   ```
   Скрипт сам подтянет `project_id`, `database_id` и `firebase_api_key` из `app/google-services.json` и `app/src/main/res/values/firebase_applet_config.xml`.
3. Вставьте `oauth_client_id` и `oauth_client_secret` в `~/.config/pulsesync/config.json`.
4. Выполните первый вход в браузере:
   ```bash
   python3 ~/.local/bin/pulsesync_daemon.py
   ```
5. Включите автозапуск в фоне через `systemd --user`:
   ```bash
   systemctl --user enable --now pulsesync.service
   journalctl --user -u pulsesync.service -f
   ```

## Что работает

- **Плеер (MPRIS2)**: управление Spotify, Chrome/Firefox, Rhythmbox, VLC, Elisa с телефона и часов Wear OS (Play/Pause, Next, Previous, громкость), а также отображение текущего трека ПК в приложении на телефоне и часах.
- **Общие будильники**: при срабатывании будильника с пометкой `Linux GNOME` на рабочем столе звучит сигнал и появляется уведомление с кнопками **«Отложить 5 мин»** и **«Отключить»** — нажатие на ПК мгновенно останавливает звонок на телефоне и часах.
