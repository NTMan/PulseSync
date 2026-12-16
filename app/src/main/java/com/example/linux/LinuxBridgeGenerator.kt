package com.example.linux

import android.content.Context
import com.example.R

data class LinuxBridgeArtifacts(
    val pythonScript: String,
    val systemdUnit: String,
    val setupCommands: String
)

object LinuxBridgeGenerator {

    fun generate(context: Context, userId: String = ""): LinuxBridgeArtifacts {
        val databaseId = try {
            context.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            "ai-studio-android-pulsesyn-633b5ce3-396f-44a8-8321-ebd8f777a0bb"
        }

        val webClientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            "YOUR_GOOGLE_OAUTH_CLIENT_ID"
        }

        val projectId = "gen-lang-client-0774690061"
        val resolvedUid = userId.ifBlank { "YOUR_FIREBASE_UID" }

        val pythonScript = """
            |#!/usr/bin/env python3
            |\"\"\"
            |PulseSync Linux GNOME Bridge
            |Синхронизирует плеер (MPRIS2 / playerctl) и будильники с Android и Wear OS
            |через тот же Google-аккаунт и Firebase Firestore.
            |\"\"\"
            |import json
            |import os
            |import pathlib
            |import signal
            |import socket
            |import subprocess
            |import sys
            |import threading
            |import time
            |
            |from google.auth.transport.requests import Request
            |from google.oauth2.credentials import Credentials
            |from google_auth_oauthlib.flow import InstalledAppFlow
            |from google.cloud import firestore
            |
            |PROJECT_ID = "$projectId"
            |DATABASE_ID = "$databaseId"
            |CLIENT_ID = "$webClientId"
            |DEVICE_ID = f"linux_{socket.gethostname().lower().replace('.', '_')[:24]}"
            |DEVICE_NAME = f"{socket.gethostname()} (GNOME)"
            |CONFIG_DIR = pathlib.Path.home() / ".config" / "pulsesync"
            |TOKEN_FILE = CONFIG_DIR / "token.json"
            |CLIENT_SECRET_FILE = CONFIG_DIR / "client_secret.json"
            |SCOPES = [
            |    "openid",
            |    "https://www.googleapis.com/auth/userinfo.email",
            |    "https://www.googleapis.com/auth/datastore",
            |]
            |
            |stop_event = threading.Event()
            |ringing_proc = None
            |
            |def get_credentials():
            |    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
            |    creds = None
            |    if TOKEN_FILE.exists():
            |        creds = Credentials.from_authorized_user_file(str(TOKEN_FILE), SCOPES)
            |    if not creds or not creds.valid:
            |        if creds and creds.expired and creds.refresh_token:
            |            creds.refresh(Request())
            |        else:
            |            if not CLIENT_SECRET_FILE.exists():
            |                print(f"Поместите OAuth Desktop JSON в {CLIENT_SECRET_FILE}")
            |                sys.exit(1)
            |            flow = InstalledAppFlow.from_client_secrets_file(str(CLIENT_SECRET_FILE), SCOPES)
            |            creds = flow.run_local_server(port=0)
            |        TOKEN_FILE.write_text(creds.to_json())
            |    return creds
            |
            |def run_cmd(cmd):
            |    try:
            |        return subprocess.check_output(cmd, stderr=subprocess.DEVNULL, text=True).strip()
            |    except Exception:
            |        return ""
            |
            |def mpris_metadata():
            |    status = run_cmd(["playerctl", "status"])
            |    title = run_cmd(["playerctl", "metadata", "title"]) or "GNOME Media"
            |    artist = run_cmd(["playerctl", "metadata", "artist"]) or "Linux MPRIS2"
            |    player = run_cmd(["playerctl", "-l"]).splitlines()
            |    return {
            |        "playing": status == "Playing",
            |        "title": title[:150],
            |        "artist": artist[:150],
            |        "player": (player[0] if player else "MPRIS2")[:80],
            |    }
            |
            |def handle_media_command(action, volume=None):
            |    if action == "play_pause":
            |        subprocess.run(["playerctl", "play-pause"], check=False)
            |    elif action == "play":
            |        subprocess.run(["playerctl", "play"], check=False)
            |    elif action == "pause":
            |        subprocess.run(["playerctl", "pause"], check=False)
            |    elif action == "next":
            |        subprocess.run(["playerctl", "next"], check=False)
            |    elif action == "previous":
            |        subprocess.run(["playerctl", "previous"], check=False)
            |    elif action == "set_volume" and volume is not None:
            |        subprocess.run(["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", f"{int(volume)}%"], check=False)
            |
            |def start_gnome_alarm(label):
            |    global ringing_proc
            |    subprocess.run([
            |        "notify-send", "-u", "critical", "-a", "PulseSync",
            |        f"Будильник: {label}", "Отложите или отключите на телефоне, часах или ПК"
            |    ], check=False)
            |    if ringing_proc is None or ringing_proc.poll() is not None:
            |        ringing_proc = subprocess.Popen(
            |            ["sh", "-c", "while true; do paplay /usr/share/sounds/freedesktop/stereo/alarm-clock-elapsed.oga; sleep 1; done"]
            |        )
            |
            |def stop_gnome_alarm():
            |    global ringing_proc
            |    if ringing_proc is not None and ringing_proc.poll() is None:
            |        ringing_proc.terminate()
            |        ringing_proc = None
            |
            |def main():
            |    creds = get_credentials()
            |    # Получите uid пользователя через Firebase Auth tokeninfo или переменную PULSESYNC_UID
            |    uid = os.environ.get("PULSESYNC_UID")
            |    if not uid:
            |        print("Задайте переменную окружения PULSESYNC_UID (ваш UID из экрана настроек приложения).")
            |        sys.exit(1)
            |
            |    db = firestore.Client(project=PROJECT_ID, database=DATABASE_ID, credentials=creds)
            |    user_ref = db.collection("users").document(uid)
            |
            |    def on_command_snapshot(col_snapshot, changes, read_time):
            |        for doc in col_snapshot:
            |            data = doc.to_dict() or {}
            |            if data.get("targetPlatform") in ("linux", "all") and data.get("status") == "pending":
            |                handle_media_command(data.get("action"), data.get("volumePercent"))
            |                doc.reference.update({"status": "executed", "updatedAt": firestore.SERVER_TIMESTAMP})
            |
            |    def on_alarm_snapshot(col_snapshot, changes, read_time):
            |        any_ringing = False
            |        for doc in col_snapshot:
            |            data = doc.to_dict() or {}
            |            if "linux" in (data.get("targetPlatforms") or []) and data.get("ringState") == "ringing":
            |                any_ringing = True
            |                start_gnome_alarm(data.get("label", "PulseSync"))
            |        if not any_ringing:
            |            stop_gnome_alarm()
            |
            |    cmd_watch = user_ref.collection("mediaCommands").where("status", "==", "pending").on_snapshot(on_command_snapshot)
            |    alarm_watch = user_ref.collection("alarms").on_snapshot(on_alarm_snapshot)
            |
            |    dev_ref = user_ref.collection("devices").document(DEVICE_ID)
            |    dev_ref.set({
            |        "name": DEVICE_NAME,
            |        "platform": "linux",
            |        "online": True,
            |        "activePlayerName": "GNOME MPRIS2",
            |        "batteryPercent": 100,
            |        "lastSeenAt": firestore.SERVER_TIMESTAMP,
            |        "createdAt": firestore.SERVER_TIMESTAMP,
            |        "updatedAt": firestore.SERVER_TIMESTAMP,
            |    }, merge=True)
            |
            |    try:
            |        while not stop_event.is_set():
            |            meta = mpris_metadata()
            |            dev_ref.update({
            |                "online": True,
            |                "activePlayerName": meta["player"],
            |                "lastSeenAt": firestore.SERVER_TIMESTAMP,
            |                "updatedAt": firestore.SERVER_TIMESTAMP,
            |            })
            |            time.sleep(10)
            |    finally:
            |        stop_gnome_alarm()
            |        cmd_watch.unsubscribe()
            |        alarm_watch.unsubscribe()
            |
            |if __name__ == "__main__":
            |    signal.signal(signal.SIGINT, lambda *_: stop_event.set())
            |    signal.signal(signal.SIGTERM, lambda *_: stop_event.set())
            |    main()
        """.trimMargin()

        val systemdUnit = """
            |[Unit]
            |Description=PulseSync GNOME Media & Alarm Bridge
            |After=graphical-session.target network-online.target
            |
            |[Service]
            |ExecStart=%h/.local/bin/pulsesync_gnome_bridge.py
            |Environment=PULSESYNC_UID=$resolvedUid
            |Restart=always
            |RestartSec=5
            |
            |[Install]
            |WantedBy=default.target
        """.trimMargin()

        val setupCommands = """
            |# 1. Установите зависимости в Fedora / Ubuntu / Arch:
            |sudo dnf install -y playerctl libnotify pulseaudio-utils || sudo apt install -y playerctl libnotify-bin pulseaudio-utils
            |pip install --user google-cloud-firestore google-auth-oauthlib
            |
            |# 2. Сохраните скрипт и включите службу пользователя:
            |mkdir -p ~/.local/bin ~/.config/systemd/user
            |chmod +x ~/.local/bin/pulsesync_gnome_bridge.py
            |systemctl --user daemon-reload
            |systemctl --user enable --now pulsesync-bridge.service
        """.trimMargin()

        return LinuxBridgeArtifacts(
            pythonScript = pythonScript,
            systemdUnit = systemdUnit,
            setupCommands = setupCommands
        )
    }
}
