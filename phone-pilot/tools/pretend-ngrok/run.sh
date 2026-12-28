#!/bin/sh
# Runs the pretend ngrok server. The app's "pretend" build trusts the certificate made here, so run this once before
# building it.
set -e
cd "$(dirname "$0")"
if [ ! -f server.pem ]; then
    openssl req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.pem -days 3650 -subj "/CN=Pretend CA" \
        -addext "basicConstraints=critical,CA:TRUE"
    openssl req -newkey rsa:2048 -nodes -keyout server.key -out server.csr -subj "/CN=pretend"
    printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n' > server.ext
    openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -out server.pem -days 3650 -extfile server.ext
fi
exec go run . "$@"
