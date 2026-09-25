#!/usr/bin/env bash
set -Eeuo pipefail

# Prepare and validate the Node/Express web app.
# This project is a server-rendered web service, so its build artifact is the
# installed dependency tree plus a syntax-checked server entry point.

WEB_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

trap 'printf "\nWeb build failed at line %s. See the output above for the first error.\n" "$LINENO" >&2' ERR

command -v node >/dev/null 2>&1 || {
    echo "Error: Node.js is required. Enable the Node.js module, then run this script again." >&2
    exit 1
}
command -v npm >/dev/null 2>&1 || {
    echo "Error: npm is required. Enable the Node.js module, then run this script again." >&2
    exit 1
}

cd "$WEB_DIR"
echo "Using Node: $(node --version)"

if [[ -f package-lock.json ]]; then
    npm ci --no-audit --no-fund
else
    npm install --no-audit --no-fund
fi

npm run build

printf "\nWeb build check completed successfully.\n"
printf "Run locally with: cd %s && npm start\n" "$WEB_DIR"