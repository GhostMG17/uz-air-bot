#!/usr/bin/env bash
#
# Установка или обновление UZ Air Bot на сервере Ubuntu как службы systemd.
#
# Запуск (из папки, где лежат uz-air-bot.jar и этот скрипт):
#   sudo bash install.sh                 — установить или обновить
#   sudo bash install.sh --reconfigure   — заново ввести токен и ключ IQAir
#
# Что делает:
#   1. ставит Java, если её нет (и добавляет swap на маленьких серверах);
#   2. создаёт системного пользователя airbot без права входа;
#   3. копирует бота в /opt/uz-air-bot (и users.txt, если вы его положили рядом);
#   4. спрашивает токен и ключ и хранит их в /etc/uz-air-bot.env (доступ только у root);
#   5. создаёт службу, которая сама перезапускается при сбое и после перезагрузки.
#
set -euo pipefail

APP=uz-air-bot
APP_DIR=/opt/$APP
ENV_FILE=/etc/$APP.env
SERVICE_FILE=/etc/systemd/system/$APP.service
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$SCRIPT_DIR/$APP.jar"

if [[ $EUID -ne 0 ]]; then
  echo "Запустите через sudo: sudo bash install.sh"
  exit 1
fi
if [[ ! -f "$JAR" ]]; then
  echo "Не найден $JAR — положите uz-air-bot.jar в одну папку с install.sh."
  exit 1
fi

# --- 1. Swap: на сервере с 1 ГБ памяти так надёжнее ставить пакеты ---
mem_mb=$(free -m | awk '/^Mem:/ {print $2}')
if [[ -z "$(swapon --noheadings)" && "$mem_mb" -lt 1500 && ! -f /swapfile ]]; then
  echo "==> Добавляю swap 1 ГБ (памяти всего ${mem_mb} МБ)..."
  fallocate -l 1G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile >/dev/null
  swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

# --- 2. Java ---
if ! command -v java >/dev/null 2>&1; then
  echo "==> Устанавливаю Java (пару минут)..."
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-21-jre-headless >/dev/null
fi
JAVA_BIN="$(command -v java)"
echo "==> $("$JAVA_BIN" -version 2>&1 | head -1)"

# --- 3. Пользователь и файлы ---
if ! id -u airbot >/dev/null 2>&1; then
  useradd --system --home-dir "$APP_DIR" --shell /usr/sbin/nologin airbot
fi
mkdir -p "$APP_DIR"
install -m 644 "$JAR" "$APP_DIR/$APP.jar"
if [[ -f "$SCRIPT_DIR/users.txt" && ! -f "$APP_DIR/users.txt" ]]; then
  install -m 644 "$SCRIPT_DIR/users.txt" "$APP_DIR/users.txt"
  echo "==> Перенесены пользователи и подписки из users.txt"
fi
chown -R airbot:airbot "$APP_DIR"

# --- 4. Токен и ключ (вводятся скрыто, не попадают в историю команд) ---
if [[ ! -f "$ENV_FILE" || "${1:-}" == "--reconfigure" ]]; then
  BOT_TOKEN=""
  while [[ -z "$BOT_TOKEN" ]]; do
    read -rsp "Токен бота от @BotFather (ввод скрыт): " BOT_TOKEN
    echo
  done
  read -rsp "Ключ IQAir (ввод скрыт; Enter — работать без IQAir): " IQAIR_KEY
  echo
  (
    umask 077
    printf 'BOT_TOKEN=%s\nIQAIR_KEY=%s\nDATA_FILE=%s/users.txt\n' \
      "$BOT_TOKEN" "$IQAIR_KEY" "$APP_DIR" > "$ENV_FILE"
  )
  chmod 600 "$ENV_FILE"
  echo "==> Настройки сохранены в $ENV_FILE"
else
  echo "==> Использую сохранённые настройки ($ENV_FILE). Сменить: sudo bash install.sh --reconfigure"
fi

# --- 5. Служба systemd ---
cat > "$SERVICE_FILE" <<EOF
[Unit]
Description=UZ Air Bot (Telegram)
After=network-online.target
Wants=network-online.target

[Service]
User=airbot
WorkingDirectory=$APP_DIR
EnvironmentFile=$ENV_FILE
Environment=LANG=C.UTF-8
ExecStart=$JAVA_BIN -Xmx200m -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -jar $APP_DIR/$APP.jar
Restart=always
RestartSec=10
NoNewPrivileges=true
ProtectSystem=full
ProtectHome=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable "$APP" >/dev/null 2>&1
systemctl restart "$APP"

echo "==> Бот запущен. Первые строки журнала:"
sleep 6
journalctl -u "$APP" -n 12 --no-pager -o cat || true
echo
echo "Готово! Полезные команды:"
echo "  sudo journalctl -u $APP -f        — смотреть журнал в реальном времени (выход: Ctrl+C)"
echo "  sudo systemctl restart $APP       — перезапустить"
echo "  sudo systemctl stop $APP          — остановить"
echo "  sudo systemctl status $APP        — состояние"
