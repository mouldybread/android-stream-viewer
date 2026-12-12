#!/usr/bin/env bash
# Checks a release APK: it is signed by exactly one certificate, that certificate is the expected
# one and, when given, versionName and versionCode match.
#
#   verify-apk.sh APK EXPECTED_CERT_SHA256 [VERSION_NAME VERSION_CODE]
#
# EXPECTED_CERT_SHA256 is the repository variable of the same name (64 hex digits, colons allowed).
# apksigner and aapt2 come from the Android SDK on the runner.
set -euo pipefail

apk=${1:?usage: verify-apk.sh APK EXPECTED_CERT_SHA256 [VERSION_NAME VERSION_CODE]}
expected=${2:-}
want_name=${3:-}
want_code=${4:-}

fail() {
    echo "::error::$*"
    exit 1
}

[ -f "$apk" ] || fail "$apk does not exist"
case "$apk" in
    *unsigned*) fail "$apk is unsigned" ;;
esac

expected=$(printf '%s' "$expected" | tr -d ': \r\n' | tr 'A-F' 'a-f')
if ! [[ "$expected" =~ ^[0-9a-f]{64}$ ]]; then
    fail "The repository variable EXPECTED_CERT_SHA256 must be a SHA-256 digest (64 hex digits)"
fi

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
tools=$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -n 1 || true)
tools=${tools%/}
if [ -z "$tools" ] || [ ! -x "$tools/apksigner" ] || [ ! -x "$tools/aapt2" ]; then
    fail "apksigner and aapt2 were not found in the Android SDK build tools"
fi

certs=$("$tools/apksigner" verify --print-certs "$apk") || fail "apksigner rejected $apk"
# One signer prints one SHA-256 line, whatever the label ("Signer #1" or "Signer (minSdkVersion=...)").
digest_re='^Signer .*certificate SHA-256 digest: '
signers=$(grep -cE "$digest_re" <<<"$certs" || true)
if [ "$signers" -ne 1 ]; then
    echo "apksigner (build tools ${tools##*/}) printed:"
    echo "$certs"
    fail "Expected one signer, found $signers"
fi
actual=$(sed -nE "s/${digest_re}//p" <<<"$certs" | tr -d ' \r' | tr 'A-F' 'a-f')
if [ "$actual" != "$expected" ]; then
    fail "Signing certificate $actual is not the expected $expected"
fi

badging=$("$tools/aapt2" dump badging "$apk" | sed -n '/^package:/p')
actual_name=$(sed -n "s/.* versionName='\([^']*\)'.*/\1/p" <<<"$badging")
actual_code=$(sed -n "s/.* versionCode='\([^']*\)'.*/\1/p" <<<"$badging")
if [ -n "$want_name" ] && [ "$actual_name" != "$want_name" ]; then
    fail "versionName is '$actual_name', wanted '$want_name'"
fi
if [ -n "$want_code" ] && [ "$actual_code" != "$want_code" ]; then
    fail "versionCode is '$actual_code', wanted '$want_code'"
fi

echo "ok: $apk is signed by $actual, versionName $actual_name, versionCode $actual_code"
