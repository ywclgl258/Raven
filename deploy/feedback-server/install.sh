#!/usr/bin/env bash
# Installs the Raven feedback service beside the existing website vhost.
# Does not print or store the admin password in the repository.
set -euo pipefail
set +x
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
umask 022

if [[ ${EUID} -ne 0 ]]; then
    printf 'Run as root.\n' >&2
    exit 1
fi

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
APP_DIR=/opt/raven-feedback
DATA_DIR=/var/lib/raven-feedback
ENV_FILE=/etc/raven-feedback.env
NGINX_CONF=/etc/nginx-ai/nginx.conf
NGINX_PID=/run/nginx-ai.pid
SITE_CONF=/etc/nginx-ai/sites/raven-website.conf

case "${1:-}" in
    '') password_mode=bootstrap ;;
    --rotate-admin-password) password_mode=rotate ;;
    *) printf 'Usage: %s [--rotate-admin-password]\n' "$0" >&2; exit 2 ;;
esac
bootstrap_password=${RAVEN_FEEDBACK_ADMIN_PASSWORD:-}
unset RAVEN_FEEDBACK_ADMIN_PASSWORD
if [[ "$password_mode" == rotate && -z "$bootstrap_password" ]]; then
    read -rsp 'New admin password: ' bootstrap_password </dev/tty
    printf '\n' >&2
fi

exec 9>/run/raven-feedback-install.lock
flock 9
id raven-feedback >/dev/null 2>&1 || useradd --system --home "$DATA_DIR" --shell /usr/sbin/nologin raven-feedback
if [[ -L "$DATA_DIR" || -L "$ENV_FILE" ]]; then
    printf 'Expected a real data directory and configuration file.\n' >&2
    exit 1
fi
install -d -o raven-feedback -g raven-feedback -m 0750 "$DATA_DIR"
runuser -u raven-feedback -- mkdir -p -- "$DATA_DIR/logs"

# Build in a new directory under /opt. The previous installation is never a source of code.
release=$(mktemp -d /opt/.raven-feedback-release.XXXXXXXX)
switch=$(mktemp -d /opt/.raven-feedback-switch.XXXXXXXX)
cleanup() {
    if [[ ! -L "$APP_DIR" || "$(readlink "$APP_DIR")" != "$release" ]]; then
        rm -rf -- "$release"
    fi
    if [[ -d "$switch/previous" ]]; then
        printf 'Previous application directory is quarantined at %s/previous\n' "$switch" >&2
    else
        rm -rf -- "$switch"
    fi
}
trap cleanup EXIT
cd "$release"
install -m 0644 "$SCRIPT_DIR/app.py" "$SCRIPT_DIR/store.py" "$SCRIPT_DIR/export_feedback.py" "$SCRIPT_DIR/requirements.txt" .
install -d -m 0755 static
install -m 0644 "$SCRIPT_DIR/static/admin.html" "$SCRIPT_DIR/static/admin.js" static/
python3 -I -m venv "$release/.venv"
"$release/.venv/bin/python" -I -m pip --isolated install --disable-pip-version-check -r requirements.txt
chmod 0755 "$release"

credential_command=("$release/.venv/bin/python" -I -B "$release/store.py" --database "$DATA_DIR/feedback.sqlite3" "$password_mode")
if [[ -n "$bootstrap_password" || "$password_mode" == rotate ]]; then
    printf '%s' "$bootstrap_password" | runuser -u raven-feedback -- "${credential_command[@]}"
elif [[ -f "$ENV_FILE" ]]; then
    # Let systemd parse legacy quoting. The password is available only to this one-shot process.
    systemd-run --quiet --wait --pipe --collect -p User=raven-feedback \
        -p "EnvironmentFile=$ENV_FILE" "${credential_command[@]}" --legacy-environment
else
    runuser -u raven-feedback -- "${credential_command[@]}" </dev/null
fi
unset bootstrap_password

# Preserve all other settings while atomically removing the legacy bootstrap assignment.
python3 -I - "$ENV_FILE" <<'PY'
import os, pathlib, re, sys, tempfile

path = pathlib.Path(sys.argv[1])
if path.exists():
    raw = path.read_bytes()
    assignment = re.compile(
        rb'''^[ \t]*(?P<name>[A-Za-z_][A-Za-z0-9_]*)[ \t]*=[ \t]*'''
        rb'''(?:'[^']*'|"(?:[^"\\]|\\[\s\S])*"|(?:\\[\s\S]|[^\\\r\n])*)[^\r\n]*(?:\r?\n|$)''',
        re.MULTILINE,
    )
    cleaned = assignment.sub(
        lambda setting: b"" if setting["name"] == b"RAVEN_FEEDBACK_ADMIN_PASSWORD" else setting[0], raw,
    )
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix=f".{path.name}.", delete=False) as stream:
        temp = pathlib.Path(stream.name)
        try:
            stream.write(cleaned)
            stream.close()
            os.replace(temp, path)
        finally:
            temp.unlink(missing_ok=True)
PY

previous_release=
ln -s -- "$release" "$switch/current"
if systemctl is-active --quiet raven-feedback.service; then
    systemctl stop raven-feedback.service
fi
if [[ -L "$APP_DIR" ]]; then
    previous_release=$(readlink "$APP_DIR")
elif [[ -e "$APP_DIR" ]]; then
    mv -T -- "$APP_DIR" "$switch/previous"
fi
mv -Tf -- "$switch/current" "$APP_DIR"
cd /

wait_for_health() {
    for _ in $(seq 1 30); do
        if python3 -I - <<'PY' >/dev/null 2>&1
import http.client, json
connection = http.client.HTTPConnection("127.0.0.1", 8765, timeout=2)
connection.request("GET", "/api/feedback/health")
payload = json.load(connection.getresponse())
if payload.get("status") != "ok":
    raise SystemExit(1)
PY
        then
            return 0
        fi
        sleep 1
    done
    return 1
}

install -m 0644 "$SCRIPT_DIR/raven-feedback.service" /etc/systemd/system/raven-feedback.service
install -m 0644 "$SCRIPT_DIR/raven-feedback-maintenance.service" "$SCRIPT_DIR/raven-feedback-maintenance.timer" /etc/systemd/system/
systemctl daemon-reload
# Pick up new files and the environment file immediately; a failed restart must abort the install
# instead of leaving a half-updated service behind.
systemctl enable raven-feedback.service
if ! systemctl restart raven-feedback.service || ! systemctl is-active --quiet raven-feedback.service; then
    printf 'raven-feedback.service failed to start; see: journalctl -u raven-feedback -n 50\n' >&2
    exit 1
fi
if ! wait_for_health; then
    printf 'Feedback health check failed; see: journalctl -u raven-feedback -n 50\n' >&2
    exit 1
fi
systemctl enable --now raven-feedback-maintenance.timer
if [[ "$previous_release" =~ ^/opt/\.raven-feedback-release\.[A-Za-z0-9]{8}$ && "$previous_release" != "$release" ]]; then
    rm -rf -- "$previous_release"
fi
if [[ -d "$switch/previous" ]]; then
    rm -rf -- "$switch/previous"
fi

SNIPPET=/etc/nginx-ai/snippets/raven-feedback.conf
install -d -m 0755 /etc/nginx-ai/snippets
install -m 0644 "$SCRIPT_DIR/nginx-raven-feedback.conf" "$SNIPPET"
# The repo vhost may already declare these locations inline; do not double-include them.
if grep -q "location = /api/feedback" "$SITE_CONF"; then
    printf 'Website vhost already routes the feedback API; skipping snippet include.\n'
elif ! grep -q "snippets/raven-feedback.conf" "$SITE_CONF"; then
    python3 -I - "$SITE_CONF" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
needle = "    location / {\n        return 404;\n    }"
insert = "    include /etc/nginx-ai/snippets/raven-feedback.conf;\n\n" + needle
if needle not in text:
    raise SystemExit("website vhost has no terminal location / block; add the snippet manually")
path.write_text(text.replace(needle, insert, 1))
PY
fi

/usr/sbin/nginx -t -c "$NGINX_CONF" -p /etc/nginx-ai
kill -HUP "$(cat "$NGINX_PID")"
printf 'Raven feedback installed: https://ywclgl258.us.ci/admin\n'
