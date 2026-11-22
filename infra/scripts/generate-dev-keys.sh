#!/usr/bin/env bash
# Generates the RSA key pair that signs the access tokens in development (ADR-0008).
# The keys go to infra/keys/, which Git ignores: no private key ever enters the repository.
# Usage, from the repository root: infra/scripts/generate-dev-keys.sh
set -Eeuo pipefail

keys_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/keys"
mkdir -p "$keys_dir"

if [[ -f "$keys_dir/jwt-private.pem" ]]; then
    echo "Keys already present in $keys_dir: delete them first to generate new ones." >&2
    exit 1
fi

# PKCS#8 private key, as Spring Security's RsaKeyConverters.pkcs8() expects; X.509 public key.
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$keys_dir/jwt-private.pem"
openssl pkey -in "$keys_dir/jwt-private.pem" -pubout -out "$keys_dir/jwt-public.pem"
chmod 600 "$keys_dir/jwt-private.pem"
echo "Generated $keys_dir/jwt-private.pem and $keys_dir/jwt-public.pem"
