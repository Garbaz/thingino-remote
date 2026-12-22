#!/usr/bin/env bash
# Fails unless <apk> is signed with the release key, whose certificate is in app/release-cert.sha256.
#
# Usage: scripts/check-signature.sh <apk>
set -euo pipefail
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
apksigner=$(find "$sdk/build-tools" -mindepth 2 -maxdepth 2 -name apksigner | sort -V | tail -n 1)
[[ -n $apksigner ]] || { echo "No apksigner in $sdk/build-tools (set ANDROID_HOME)" >&2; exit 1; }
expected=$(<"$(dirname "$0")/../app/release-cert.sha256")
signer=$("$apksigner" verify --print-certs "$1" 2>/dev/null | grep -oP 'certificate SHA-256 digest: \K\S+' | sort -u) || true
[[ $signer == "$expected" ]] || { echo "$1 is signed with ${signer:-nothing}, not the release key $expected" >&2; exit 1; }
