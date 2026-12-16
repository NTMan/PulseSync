#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

BIN_DIR="$HOME/.local/bin"
CFG_DIR="$HOME/.config/pulsesync"
SYSTEMD_DIR="$HOME/.config/systemd/user"

mkdir -p "$BIN_DIR" "$CFG_DIR" "$SYSTEMD_DIR"

cp "$SCRIPT_DIR/pulsesync_daemon.py" "$BIN_DIR/pulsesync_daemon.py"
chmod +x "$BIN_DIR/pulsesync_daemon.py"

cp "$SCRIPT_DIR/pulsesync.service" "$SYSTEMD_DIR/pulsesync.service"

if [ ! -f "$CFG_DIR/config.json" ]; then
  python3 - "$REPO_ROOT" "$CFG_DIR/config.json" <<'PY'
import json, re, sys, pathlib

repo_root = pathlib.Path(sys.argv[1])
out_path = pathlib.Path(sys.argv[2])

gs_path = repo_root / "app" / "google-services.json"
xml_path = repo_root / "app" / "src" / "main" / "res" / "values" / "firebase_applet_config.xml"

project_id = ""
api_key = ""
if gs_path.exists():
    gs = json.loads(gs_path.read_text(encoding="utf-8"))
    project_id = gs.get("project_info", {}).get("project_id", "")
    keys = gs.get("api_key") or []
    if not keys and gs.get("client"):
        keys = gs["client"][0].get("api_key") or []
    if keys:
        api_key = keys[0].get("current_key", "")

database_id = ""
if xml_path.exists():
    m = re.search(r'name="firestore_database_id"[^>]*>([^<]+)<', xml_path.read_text(encoding="utf-8"))
    if m:
        database_id = m.group(1).strip()

config = {
    "project_id": project_id,
    "database_id": database_id,
    "firebase_api_key": api_key,
    "oauth_client_id": "PASTE_DESKTOP_OAUTH_CLIENT_ID.apps.googleusercontent.com",
    "oauth_client_secret": "PASTE_DESKTOP_OAUTH_CLIENT_SECRET"
}
out_path.write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")
print(f"Created {out_path}")
PY
fi

systemctl --user daemon-reload || true

echo ""
echo "Установка завершена."
echo "1. Впишите oauth_client_id и oauth_client_secret (Desktop OAuth client из Google Cloud Console) в:"
echo "   $CFG_DIR/config.json"
echo "2. Выполните первый интерактивный вход в Google-аккаунт:"
echo "   python3 $BIN_DIR/pulsesync_daemon.py"
echo "3. После входа включите фоновую службу:"
echo "   systemctl --user enable --now pulsesync.service"
