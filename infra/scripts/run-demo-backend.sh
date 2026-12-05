#!/usr/bin/env bash
# Starts the backend with the "demo" profile against the development database of infra/compose.yaml.
# The demo profile reads only environment variables: this script takes them from infra/.env and
# points at the development signing keys (infra/scripts/generate-dev-keys.sh). On the first start the
# demo seed creates alice@bankingsim.demo and bob@bankingsim.demo (password: demo-password-only).
# Usage, from the repository root: infra/scripts/run-demo-backend.sh
set -Eeuo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if [[ ! -f "$root/infra/.env" ]]; then
    echo "Missing infra/.env: copy infra/.env.example and set the development passwords." >&2
    exit 1
fi
if [[ ! -f "$root/infra/keys/jwt-private.pem" ]]; then
    "$root/infra/scripts/generate-dev-keys.sh"
fi

set -a
# shellcheck disable=SC1091
source <(grep -E '^BANKINGSIM_DB_[A-Z_]+=' "$root/infra/.env" | tr -d '\r')
set +a
# Relative to backend/, where the application starts: portable across Linux, macOS and Git Bash.
export BANKINGSIM_JWT_PRIVATE_KEY="file:../infra/keys/jwt-private.pem"
export BANKINGSIM_JWT_PUBLIC_KEY="file:../infra/keys/jwt-public.pem"

cd "$root/backend"
exec ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=demo
