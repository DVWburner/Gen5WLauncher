#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ ! -f node_modules/tsx/package.json ] || [ package-lock.json -nt node_modules/.package-lock.json ]; then
  npm ci
fi
exec npm start
