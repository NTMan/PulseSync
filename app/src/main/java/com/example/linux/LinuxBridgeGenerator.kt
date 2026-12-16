package com.example.linux

import android.content.Context
import com.example.R
import com.google.firebase.FirebaseOptions

data class LinuxBridgeArtifacts(
    val configJson: String,
    val systemdUnit: String,
    val setupCommands: String
)

object LinuxBridgeGenerator {

    fun generate(context: Context): LinuxBridgeArtifacts {
        val options = FirebaseOptions.fromResource(context)
        val projectId = options?.projectId.orEmpty().ifBlank { "gen-lang-client-0774690061" }
        val apiKey = options?.apiKey.orEmpty().ifBlank { "YOUR_FIREBASE_API_KEY" }
        val databaseId = try {
            context.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            "(default)"
        }

        val configJson = """
            |{
            |  "project_id": "$projectId",
            |  "database_id": "$databaseId",
            |  "firebase_api_key": "$apiKey",
            |  "oauth_client_id": "PASTE_DESKTOP_OAUTH_CLIENT_ID.apps.googleusercontent.com",
            |  "oauth_client_secret": "PASTE_DESKTOP_OAUTH_CLIENT_SECRET"
            |}
        """.trimMargin()

        val systemdUnit = """
            |[Unit]
            |Description=PulseSync GNOME Media & Alarm Sync Daemon
            |After=graphical-session.target network-online.target
            |Wants=network-online.target
            |
            |[Service]
            |Type=simple
            |ExecStart=/usr/bin/python3 %h/.local/bin/pulsesync_daemon.py
            |Restart=always
            |RestartSec=5
            |
            |[Install]
            |WantedBy=default.target
        """.trimMargin()

        val setupCommands = """
            |# 1. Установите системные утилиты (Fedora / Ubuntu / Arch):
            |sudo dnf install -y python3 playerctl libnotify pipewire-utils
            |# или Ubuntu: sudo apt install -y python3 playerctl libnotify-bin pulseaudio-utils
            |
            |# 2. В папке репозитория запустите установщик (без pip-зависимостей):
            |chmod +x linux/install.sh
            |./linux/install.sh
            |
            |# 3. Вставьте Desktop OAuth Client ID/Secret в ~/.config/pulsesync/config.json
            |#    и выполните первый вход в Google-аккаунт:
            |python3 ~/.local/bin/pulsesync_daemon.py
            |
            |# 4. Включите автозапуск в GNOME:
            |systemctl --user enable --now pulsesync.service
        """.trimMargin()

        return LinuxBridgeArtifacts(
            configJson = configJson,
            systemdUnit = systemdUnit,
            setupCommands = setupCommands
        )
    }
}
