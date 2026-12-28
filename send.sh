#!/bin/sh
# Tests and builds the application here and copies the ready program to the server. Settings and secrets there stay.
set -eu
server="${1:?Usage: ./send.sh <server>}"
cd "$(dirname "$0")"
./gradlew test installDist -q --console=plain
rsync -aR --delete build/install/hotel-wifi-desk "${server}:hotel-wifi-desk/"
rsync -a Dockerfile .dockerignore compose.yaml Caddyfile make-root.sh .env.example "${server}:hotel-wifi-desk/"
echo "Sent. Start it on the server: cd hotel-wifi-desk && sudo docker compose up -d --build"
