#!/bin/sh
# The whole application with an invented hotel. Login: demo, password: demo-demo-demo
set -e
cd "$(dirname "$0")"
mkdir -p build/demo
printf 'demo-network-password' > build/demo/wifi
export DESK_ROUTER_URL=simulated DESK_DATABASE=build/demo/desk.db DESK_PORT="${DESK_PORT:-8080}"
export DESK_PUBLIC_URL="http://localhost:$DESK_PORT"
export DESK_WIFI_NAME="Demo Hotel" DESK_WIFI_PASSWORD_FILE=build/demo/wifi DESK_WIFI_SIGN_IN_PAGE=demo.hotel
exec ./gradlew run -q --console=plain
