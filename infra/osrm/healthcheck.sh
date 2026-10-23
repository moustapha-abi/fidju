#!/bin/sh
# Contrôle de santé du service `osrm` : le serveur répond et trouve une route près du centre de
# Ziguinchor. L'image OSRM peut être basée sur Alpine (wget de busybox) ou sur Debian (bash,
# sans wget) : on prend l'outil présent.
path='/nearest/v1/driving/-16.2719,12.5833'

if command -v wget >/dev/null 2>&1; then
  wget -q -O - "http://127.0.0.1:5000${path}" | grep -q '"code":"Ok"'
elif command -v bash >/dev/null 2>&1; then
  # shellcheck disable=SC2016
  bash -c 'exec 3<>/dev/tcp/127.0.0.1/5000 && printf "GET %s HTTP/1.0\r\nHost: localhost\r\n\r\n" "$1" >&3 && grep -q "\"code\":\"Ok\"" <&3' _ "$path"
else
  echo "Ni wget ni bash dans l'image : contrôle impossible." >&2
  exit 1
fi
