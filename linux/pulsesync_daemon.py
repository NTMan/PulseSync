#!/usr/bin/env python3
"""
PulseSync Linux GNOME Daemon

Синхронизирует медиаплеер (MPRIS2 / playerctl + PipeWire/PulseAudio) и общие
будильники (GNOME Notifications + звук) с Android-телефоном и часами Wear OS
через единый Google-аккаунт (Firebase Auth + Firestore REST API).
"""

from __future__ import annotations

import html
import http.server
import json
import os
import pathlib
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from typing import Any

CONFIG_DIR = pathlib.Path.home() / ".config" / "pulsesync"
CONFIG_FILE = CONFIG_DIR / "config.json"
SESSION_FILE = CONFIG_DIR / "session.json"

GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
FIREBASE_IDP_URL = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp"
FIREBASE_REFRESH_URL = "https://securetoken.googleapis.com/v1/token"
FIRESTORE_BASE = "https://firestore.googleapis.com/v1"

STOP_EVENT = threading.Event()


def log(msg: str) -> None:
    ts = time.strftime("%H:%M:%S")
    print(f"[{ts}] [PulseSync] {msg}", flush=True)


def detect_gnome_online_google_accounts() -> list[str]:
    """Читает привязанные Google-аккаунты из GNOME Online Accounts (информативно)."""
    if not shutil.which("gdbus"):
        return []
    try:
        out = subprocess.check_output(
            [
                "gdbus",
                "call",
                "--session",
                "--dest",
                "org.gnome.OnlineAccounts",
                "--object-path",
                "/org/gnome/OnlineAccounts",
                "--method",
                "org.freedesktop.DBus.ObjectManager.GetManagedObjects",
            ],
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=3,
        )
        emails: list[str] = []
        for token in out.split("'"):
            if "@" in token and "." in token and " " not in token and "/" not in token:
                if token not in emails:
                    emails.append(token)
        return emails
    except Exception:
        return []


def http_json(
    url: str,
    method: str = "GET",
    body: dict[str, Any] | None = None,
    headers: dict[str, str] | None = None,
) -> dict[str, Any]:
    req_headers = {"Content-Type": "application/json"}
    if headers:
        req_headers.update(headers)
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {e.code} {url}: {err_body}") from e


def http_form(url: str, params: dict[str, str]) -> dict[str, Any]:
    encoded = urllib.parse.urlencode(params).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=encoded,
        headers={"Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {e.code} {url}: {err_body}") from e


class FirebaseSession:
    """Управляет OAuth-входом через Google и авто-обновлением Firebase ID Token."""

    def __init__(self, config: dict[str, Any]) -> None:
        self.project_id: str = config["project_id"]
        self.database_id: str = config["database_id"]
        self.api_key: str = config["firebase_api_key"]
        self.oauth_client_id: str = config["oauth_client_id"]
        self.oauth_client_secret: str = config.get("oauth_client_secret", "")

        self.uid: str = ""
        self.email: str = ""
        self.id_token: str = ""
        self.refresh_token: str = ""
        self.expires_at: float = 0.0
        self._lock = threading.Lock()

    def load_or_login(self) -> None:
        CONFIG_DIR.mkdir(parents=True, exist_ok=True)
        if SESSION_FILE.exists():
            try:
                saved = json.loads(SESSION_FILE.read_text(encoding="utf-8"))
                self.uid = saved["uid"]
                self.email = saved.get("email", "")
                self.refresh_token = saved["refresh_token"]
                self.refresh_if_needed(force=True)
                log(f"Вошли как {self.email or self.uid} (из сохранённой сессии)")
                return
            except Exception as exc:
                log(f"Сохранённая сессия устарела ({exc}), выполняем новый вход…")

        self._interactive_google_login()

    def _interactive_google_login(self) -> None:
        goa_accounts = detect_gnome_online_google_accounts()
        if goa_accounts:
            log(f"Обнаружен аккаунт в GNOME Online Accounts: {', '.join(goa_accounts)}")

        state = secrets.token_urlsafe(24)
        result_box: dict[str, str] = {}
        done_event = threading.Event()

        class OAuthCallbackHandler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:  # noqa: N802
                parsed = urllib.parse.urlparse(self.path)
                if parsed.path != "/callback":
                    self.send_response(404)
                    self.end_headers()
                    return
                qs = urllib.parse.parse_qs(parsed.query)
                if qs.get("state", [""])[0] != state:
                    self.send_response(400)
                    self.end_headers()
                    self.wfile.write(b"Invalid OAuth state")
                    return
                if "error" in qs:
                    result_box["error"] = qs["error"][0]
                elif "code" in qs:
                    result_box["code"] = qs["code"][0]
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.end_headers()
                self.wfile.write(
                    (
                        "<html><body style='font-family:sans-serif;background:#0d1117;color:#f3f6fa;"
                        "display:flex;align-items:center;justify-content:center;height:100vh'>"
                        "<div><h2>PulseSync подключён</h2>"
                        "<p>Можете закрыть эту вкладку и вернуться в терминал.</p></div>"
                        "</body></html>"
                    ).encode("utf-8")
                )
                done_event.set()

            def log_message(self, fmt: str, *args: Any) -> None:
                return

        server = http.server.HTTPServer(("127.0.0.1", 0), OAuthCallbackHandler)
        port = server.server_address[1]
        redirect_uri = f"http://127.0.0.1:{port}/callback"
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()

        auth_params = {
            "client_id": self.oauth_client_id,
            "redirect_uri": redirect_uri,
            "response_type": "code",
            "scope": "openid email profile",
            "access_type": "offline",
            "prompt": "select_account",
            "state": state,
        }
        if goa_accounts:
            auth_params["login_hint"] = goa_accounts[0]

        auth_url = f"{GOOGLE_AUTH_URL}?{urllib.parse.urlencode(auth_params)}"
        log(f"Откройте ссылку для входа в Google-аккаунт:\n{auth_url}")
        webbrowser.open(auth_url)

        if not done_event.wait(timeout=180):
            server.shutdown()
            server.server_close()
            raise RuntimeError("Тайм-аут ожидания входа в браузере (180 сек).")

        server.shutdown()
        server.server_close()

        if "error" in result_box:
            raise RuntimeError(f"Ошибка Google OAuth: {html.escape(result_box['error'])}")

        code = result_box.get("code")
        if not code:
            raise RuntimeError("Google OAuth не вернул code.")

        token_payload = {
            "code": code,
            "client_id": self.oauth_client_id,
            "redirect_uri": redirect_uri,
            "grant_type": "authorization_code",
        }
        if self.oauth_client_secret:
            token_payload["client_secret"] = self.oauth_client_secret

        google_tokens = http_form(GOOGLE_TOKEN_URL, token_payload)
        google_id_token = google_tokens.get("id_token")
        if not google_id_token:
            raise RuntimeError("Не удалось получить Google id_token.")

        fb_resp = http_json(
            f"{FIREBASE_IDP_URL}?key={urllib.parse.quote(self.api_key)}",
            method="POST",
            body={
                "postBody": f"id_token={google_id_token}&providerId=google.com",
                "requestUri": "http://localhost",
                "returnIdpCredential": True,
                "returnSecureToken": True,
            },
        )

        self.uid = fb_resp["localId"]
        self.email = fb_resp.get("email", "")
        self.id_token = fb_resp["idToken"]
        self.refresh_token = fb_resp["refreshToken"]
        expires_in = int(fb_resp.get("expiresIn", "3600"))
        self.expires_at = time.time() + max(60, expires_in - 120)

        self._save_session()
        log(f"Успешный вход: {self.email} (UID: {self.uid})")

    def _save_session(self) -> None:
        CONFIG_DIR.mkdir(parents=True, exist_ok=True)
        SESSION_FILE.write_text(
            json.dumps(
                {
                    "uid": self.uid,
                    "email": self.email,
                    "refresh_token": self.refresh_token,
                },
                indent=2,
            ),
            encoding="utf-8",
        )
        os.chmod(SESSION_FILE, 0o600)

    def refresh_if_needed(self, force: bool = False) -> str:
        with self._lock:
            if not force and self.id_token and time.time() < self.expires_at:
                return self.id_token
            resp = http_form(
                f"{FIREBASE_REFRESH_URL}?key={urllib.parse.quote(self.api_key)}",
                {
                    "grant_type": "refresh_token",
                    "refresh_token": self.refresh_token,
                },
            )
            self.id_token = resp["id_token"]
            self.refresh_token = resp.get("refresh_token", self.refresh_token)
            self.uid = resp.get("user_id", self.uid)
            expires_in = int(resp.get("expires_in", "3600"))
            self.expires_at = time.time() + max(60, expires_in - 120)
            self._save_session()
            return self.id_token


class FirestoreRestClient:
    """Минималистичный клиент Firestore REST API v1 с поддержкой Security Rules."""

    def __init__(self, session: FirebaseSession) -> None:
        self.session = session
        self.doc_root = (
            f"projects/{session.project_id}/databases/{session.database_id}/documents"
        )
        self.base_url = f"{FIRESTORE_BASE}/{self.doc_root}"

    def _headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.session.refresh_if_needed()}"}

    def get_document(self, rel_path: str) -> dict[str, Any] | None:
        url = f"{self.base_url}/{rel_path}"
        try:
            return http_json(url, method="GET", headers=self._headers())
        except RuntimeError as e:
            if "HTTP 404" in str(e):
                return None
            raise

    def list_documents(self, rel_collection: str) -> list[dict[str, Any]]:
        url = f"{self.base_url}/{rel_collection}?pageSize=100"
        resp = http_json(url, method="GET", headers=self._headers())
        return resp.get("documents", [])

    def query_pending_commands(self, uid: str) -> list[dict[str, Any]]:
        url = f"{self.base_url}/users/{uid}:runQuery"
        body = {
            "structuredQuery": {
                "from": [{"collectionId": "mediaCommands"}],
                "where": {
                    "fieldFilter": {
                        "field": {"fieldPath": "status"},
                        "op": "EQUAL",
                        "value": {"stringValue": "pending"},
                    }
                },
                "limit": 50,
            }
        }
        req = urllib.request.Request(
            url,
            data=json.dumps(body).encode("utf-8"),
            headers={"Content-Type": "application/json", **self._headers()},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                rows = json.loads(resp.read().decode("utf-8") or "[]")
        except urllib.error.HTTPError as e:
            err_body = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"HTTP {e.code} {url}: {err_body}") from e
        return [row["document"] for row in rows if isinstance(row, dict) and "document" in row]

    def commit_write(
        self,
        rel_path: str,
        fields: dict[str, Any],
        update_mask: list[str] | None = None,
        server_timestamp_fields: list[str] | None = None,
    ) -> None:
        write_obj: dict[str, Any] = {
            "update": {
                "name": f"{self.doc_root}/{rel_path}",
                "fields": fields,
            }
        }
        if update_mask is not None:
            write_obj["updateMask"] = {"fieldPaths": update_mask}
        if server_timestamp_fields:
            write_obj["updateTransforms"] = [
                {"fieldPath": fp, "setToServerValue": "REQUEST_TIME"}
                for fp in server_timestamp_fields
            ]

        http_json(
            f"{FIRESTORE_BASE}/projects/{self.session.project_id}/databases/{self.session.database_id}/documents:commit",
            method="POST",
            body={"writes": [write_obj]},
            headers=self._headers(),
        )


def fs_str(val: str) -> dict[str, Any]:
    return {"stringValue": val}


def fs_int(val: int) -> dict[str, Any]:
    return {"integerValue": str(int(val))}


def fs_bool(val: bool) -> dict[str, Any]:
    return {"booleanValue": bool(val)}


def parse_fs_value(raw: dict[str, Any] | None) -> Any:
    if not raw:
        return None
    if "stringValue" in raw:
        return raw["stringValue"]
    if "integerValue" in raw:
        return int(raw["integerValue"])
    if "doubleValue" in raw:
        return float(raw["doubleValue"])
    if "booleanValue" in raw:
        return bool(raw["booleanValue"])
    if "arrayValue" in raw:
        return [parse_fs_value(v) for v in raw["arrayValue"].get("values", [])]
    if "timestampValue" in raw:
        return raw["timestampValue"]
    if "nullValue" in raw:
        return None
    return raw


def parse_fs_doc(doc: dict[str, Any]) -> dict[str, Any]:
    fields = doc.get("fields", {})
    parsed = {k: parse_fs_value(v) for k, v in fields.items()}
    parsed["_id"] = doc["name"].rsplit("/", 1)[-1]
    return parsed


def run_cmd(cmd: list[str]) -> str:
    try:
        return subprocess.check_output(cmd, stderr=subprocess.DEVNULL, text=True, timeout=2).strip()
    except Exception:
        return ""


def read_mpris_state() -> dict[str, Any]:
    if not shutil.which("playerctl"):
        return {
            "playing": False,
            "title": "GNOME Desktop",
            "artist": "Установите playerctl для MPRIS2",
            "player": "GNOME Audio",
            "position_ms": 0,
            "duration_ms": 180000,
        }
    status = run_cmd(["playerctl", "status"])
    title = run_cmd(["playerctl", "metadata", "title"]) or "GNOME Media"
    artist = run_cmd(["playerctl", "metadata", "artist"]) or "Linux MPRIS2"
    players = run_cmd(["playerctl", "-l"]).splitlines()
    player_name = (players[0] if players else "MPRIS2")[:80]
    pos_sec_str = run_cmd(["playerctl", "position"])
    dur_us_str = run_cmd(["playerctl", "metadata", "mpris:length"])
    try:
        pos_ms = max(0, int(float(pos_sec_str) * 1000)) if pos_sec_str else 0
    except ValueError:
        pos_ms = 0
    try:
        dur_ms = max(0, int(int(dur_us_str) / 1000)) if dur_us_str else 180000
    except ValueError:
        dur_ms = 180000

    return {
        "playing": status == "Playing",
        "title": title[:150],
        "artist": artist[:150],
        "player": player_name,
        "position_ms": min(pos_ms, 86400000),
        "duration_ms": min(dur_ms, 86400000),
    }


def read_volume_percent() -> int:
    if shutil.which("wpctl"):
        out = run_cmd(["wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@"])
        # Example: "Volume: 0.65"
        for part in out.split():
            try:
                return max(0, min(100, int(round(float(part) * 100))))
            except ValueError:
                continue
    if shutil.which("pactl"):
        out = run_cmd(["pactl", "get-sink-volume", "@DEFAULT_SINK@"])
        for token in out.split():
            if token.endswith("%"):
                try:
                    return max(0, min(100, int(token[:-1])))
                except ValueError:
                    continue
    return 70


def execute_media_command(action: str, volume_percent: int | None = None) -> None:
    log(f"Выполнение медиа-команды: {action} (volume={volume_percent})")
    has_playerctl = shutil.which("playerctl") is not None
    if action == "play_pause" and has_playerctl:
        subprocess.run(["playerctl", "play-pause"], check=False)
    elif action == "play" and has_playerctl:
        subprocess.run(["playerctl", "play"], check=False)
    elif action == "pause" and has_playerctl:
        subprocess.run(["playerctl", "pause"], check=False)
    elif action == "next" and has_playerctl:
        subprocess.run(["playerctl", "next"], check=False)
    elif action == "previous" and has_playerctl:
        subprocess.run(["playerctl", "previous"], check=False)
    elif action in ("play_pause", "play", "pause", "next", "previous") and not has_playerctl:
        log("playerctl не найден — установите playerctl для управления MPRIS2 плеером.")
    elif action == "set_volume" and volume_percent is not None:
        vol = max(0, min(100, int(volume_percent)))
        if shutil.which("wpctl"):
            subprocess.run(["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", f"{vol}%"], check=False)
        elif shutil.which("pactl"):
            subprocess.run(["pactl", "set-sink-volume", "@DEFAULT_SINK@", f"{vol}%"], check=False)


class GnomeAlarmController:
    """Воспроизводит сигнал будильника в GNOME и синхронизирует Snooze/Dismiss."""

    def __init__(self, fs: FirestoreRestClient, uid: str) -> None:
        self.fs = fs
        self.uid = uid
        self.active_alarm_id: str | None = None
        self.sound_proc: subprocess.Popen[bytes] | None = None
        self.notify_thread: threading.Thread | None = None

    def sync(self, alarms: list[dict[str, Any]]) -> None:
        ringing = next(
            (
                a
                for a in alarms
                if a.get("ringState") == "ringing"
                and "linux" in (a.get("targetPlatforms") or [])
            ),
            None,
        )
        if ringing and ringing["_id"] != self.active_alarm_id:
            self.start_ringing(ringing["_id"], ringing.get("label", "PulseSync"))
        elif not ringing and self.active_alarm_id is not None:
            self.stop_ringing()

    def start_ringing(self, alarm_id: str, label: str) -> None:
        self.stop_ringing()
        self.active_alarm_id = alarm_id
        log(f"Звонит общий будильник: {label}")

        sound_file = "/usr/share/sounds/freedesktop/stereo/alarm-clock-elapsed.oga"
        if shutil.which("pw-play") and os.path.exists(sound_file):
            cmd = f'while true; do pw-play "{sound_file}"; sleep 0.6; done'
            self.sound_proc = subprocess.Popen(["sh", "-c", cmd], start_new_session=True)
        elif shutil.which("paplay") and os.path.exists(sound_file):
            cmd = f'while true; do paplay "{sound_file}"; sleep 0.6; done'
            self.sound_proc = subprocess.Popen(["sh", "-c", cmd], start_new_session=True)

        if shutil.which("notify-send"):
            self.notify_thread = threading.Thread(
                target=self._run_interactive_notification,
                args=(alarm_id, label),
                daemon=True,
            )
            self.notify_thread.start()

    def _run_interactive_notification(self, alarm_id: str, label: str) -> None:
        try:
            proc = subprocess.run(
                [
                    "notify-send",
                    "-u",
                    "critical",
                    "-a",
                    "PulseSync",
                    "--wait",
                    "--action=snooze=Отложить 5 мин",
                    "--action=dismiss=Отключить",
                    f"Будильник: {label}",
                    "Нажмите для управления будильником на всех устройствах",
                ],
                capture_output=True,
                text=True,
                timeout=120,
            )
            chosen = proc.stdout.strip()
            if chosen == "snooze":
                self._send_alarm_state(alarm_id, "snoozed", int((time.time() + 300) * 1000))
                self.stop_ringing()
            elif chosen == "dismiss":
                self._send_alarm_state(alarm_id, "idle", None)
                self.stop_ringing()
        except Exception:
            pass

    def _send_alarm_state(self, alarm_id: str, ring_state: str, snooze_until_ms: int | None) -> None:
        fields: dict[str, Any] = {
            "ringState": fs_str(ring_state),
            "lastActionBy": fs_str("linux"),
            "snoozeUntilMs": fs_int(snooze_until_ms) if snooze_until_ms is not None else {"nullValue": None},
        }
        mask = ["ringState", "snoozeUntilMs", "lastActionBy", "updatedAt"]
        try:
            self.fs.commit_write(
                f"users/{self.uid}/alarms/{alarm_id}",
                fields=fields,
                update_mask=mask,
                server_timestamp_fields=["updatedAt"],
            )
            log(f"Отправлен статус будильника {alarm_id} -> {ring_state}")
        except Exception as exc:
            log(f"Не удалось обновить статус будильника: {exc}")

    def stop_ringing(self) -> None:
        if self.active_alarm_id is not None:
            log("Будильник остановлен")
        self.active_alarm_id = None
        if self.sound_proc is not None and self.sound_proc.poll() is None:
            try:
                os.killpg(self.sound_proc.pid, signal.SIGTERM)
            except Exception:
                self.sound_proc.terminate()
            self.sound_proc = None


def build_device_id() -> str:
    raw = f"linux_{socket.gethostname().lower()}"
    cleaned = "".join(ch if (ch.isalnum() or ch in "_-") else "_" for ch in raw)
    return cleaned[:48] or "linux_gnome_pc"


def load_config() -> dict[str, Any]:
    if not CONFIG_FILE.exists():
        raise FileNotFoundError(
            f"Не найден файл конфигурации {CONFIG_FILE}. Запустите ./install.sh или создайте config.json."
        )
    return json.loads(CONFIG_FILE.read_text(encoding="utf-8"))


def main() -> None:
    config = load_config()
    session = FirebaseSession(config)
    session.load_or_login()

    fs = FirestoreRestClient(session)
    uid = session.uid
    device_id = build_device_id()
    device_name = f"{socket.gethostname()} (GNOME)"
    alarm_ctrl = GnomeAlarmController(fs, uid)

    device_rel_path = f"users/{uid}/devices/{device_id}"
    media_rel_path = f"users/{uid}/mediaState/current"

    last_heartbeat = 0.0
    last_media_sig: tuple[Any, ...] | None = None

    log(f"Мост запущен для устройства {device_name} ({device_id})")

    try:
        while not STOP_EVENT.is_set():
            try:
                now = time.time()
                mpris = read_mpris_state()
                vol = read_volume_percent()

                # 1. Регистрация / Heartbeat Linux-устройства раз в 15 сек
                if now - last_heartbeat >= 15.0:
                    existing_dev = fs.get_document(device_rel_path)
                    dev_fields = {
                        "name": fs_str(device_name[:80]),
                        "platform": fs_str("linux"),
                        "online": fs_bool(True),
                        "activePlayerName": fs_str(mpris["player"]),
                        "batteryPercent": fs_int(100),
                    }
                    if existing_dev is None:
                        fs.commit_write(
                            device_rel_path,
                            fields=dev_fields,
                            update_mask=None,
                            server_timestamp_fields=["lastSeenAt", "createdAt", "updatedAt"],
                        )
                    else:
                        fs.commit_write(
                            device_rel_path,
                            fields={
                                "name": dev_fields["name"],
                                "online": dev_fields["online"],
                                "activePlayerName": dev_fields["activePlayerName"],
                                "batteryPercent": dev_fields["batteryPercent"],
                            },
                            update_mask=[
                                "name",
                                "online",
                                "activePlayerName",
                                "batteryPercent",
                                "lastSeenAt",
                                "updatedAt",
                            ],
                            server_timestamp_fields=["lastSeenAt", "updatedAt"],
                        )
                    last_heartbeat = now

                # 2. Выполняем ожидающие mediaCommands для linux / all
                cmd_docs = [parse_fs_doc(d) for d in fs.query_pending_commands(uid)]
                for cmd in cmd_docs:
                    if cmd.get("status") == "pending" and cmd.get("targetPlatform") in ("linux", "all"):
                        execute_media_command(
                            cmd.get("action", "play_pause"),
                            cmd.get("volumePercent"),
                        )
                        fs.commit_write(
                            f"users/{uid}/mediaCommands/{cmd['_id']}",
                            fields={"status": fs_str("executed")},
                            update_mask=["status", "updatedAt"],
                            server_timestamp_fields=["updatedAt"],
                        )

                # 3. Публикуем состояние плеера Linux в mediaState/current, если играет или поставлен на паузу на ПК
                media_sig = (mpris["title"], mpris["artist"], mpris["playing"], vol)
                was_playing_linux = last_media_sig is not None and bool(last_media_sig[2])
                if (mpris["playing"] or was_playing_linux) and media_sig != last_media_sig:
                    existing_media = fs.get_document(media_rel_path)
                    media_fields = {
                        "sourceDeviceId": fs_str(device_id),
                        "sourcePlatform": fs_str("linux"),
                        "trackTitle": fs_str(mpris["title"]),
                        "artist": fs_str(mpris["artist"]),
                        "playing": fs_bool(mpris["playing"]),
                        "volumePercent": fs_int(vol),
                        "positionMs": fs_int(mpris["position_ms"]),
                        "durationMs": fs_int(mpris["duration_ms"]),
                    }
                    if existing_media is None:
                        fs.commit_write(
                            media_rel_path,
                            fields=media_fields,
                            update_mask=None,
                            server_timestamp_fields=["createdAt", "updatedAt"],
                        )
                    else:
                        fs.commit_write(
                            media_rel_path,
                            fields=media_fields,
                            update_mask=list(media_fields.keys()) + ["updatedAt"],
                            server_timestamp_fields=["updatedAt"],
                        )
                    last_media_sig = media_sig

                # 4. Проверяем общие будильники
                alarms = [parse_fs_doc(d) for d in fs.list_documents(f"users/{uid}/alarms")]
                alarm_ctrl.sync(alarms)
            except Exception as loop_exc:
                log(f"Временная ошибка синхронизации (повтор через 3 сек): {loop_exc}")
                STOP_EVENT.wait(3.0)
                continue

            STOP_EVENT.wait(2.0)
    finally:
        alarm_ctrl.stop_ringing()
        try:
            fs.commit_write(
                device_rel_path,
                fields={"online": fs_bool(False)},
                update_mask=["online", "lastSeenAt", "updatedAt"],
                server_timestamp_fields=["lastSeenAt", "updatedAt"],
            )
        except Exception:
            pass
        log("Мост остановлен.")


if __name__ == "__main__":
    signal.signal(signal.SIGINT, lambda *_: STOP_EVENT.set())
    signal.signal(signal.SIGTERM, lambda *_: STOP_EVENT.set())
    main()
