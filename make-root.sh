#!/bin/sh
# Makes the root certificate that hotel computers will trust. It can vouch only for names inside the given domain,
# so a stolen key is of no use against any other site.
set -eu
domain="${1:?Usage: ./make-root.sh <domain>}"
cd "$(dirname "$0")"
umask 077
mkdir -p secrets
if [ -e secrets/root.key ]; then
    echo "secrets/root.key exists; a new one would have to be installed on every computer again" >&2
    exit 1
fi
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -sha256 -days 3650 \
    -keyout secrets/root.key -out secrets/root.crt -config /dev/stdin <<CONFIG
[req]
distinguished_name = name
x509_extensions = root
prompt = no
[name]
CN = $domain inside the hotel
[root]
basicConstraints = critical, CA:TRUE, pathlen:1
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
nameConstraints = critical, permitted;DNS:$domain, excluded;IP:0.0.0.0/0.0.0.0, excluded;IP:::/::
CONFIG
echo "Install secrets/root.crt on the desk computers; secrets/root.key never leaves the server"
