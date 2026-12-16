#!/usr/bin/env bash
# Tests the version rules in app/build.gradle.kts through the real Gradle build (printVersion).
#
#   versionCode = major*1000000 + minor*10000 + patch*100 + build
#
# A name given with -PCI_VERSION_NAME has build 0. Without it the name and the build number come
# from `git describe`. Those cases create throwaway local tags and need full history, so they are
# skipped on a shallow clone. The expected build number is counted with git, because a pull
# request is checked out as a merge commit and has more than one commit after its parent.
set -uo pipefail
cd "$(dirname "$0")/../.."

failures=0
tmp_tags=()

cleanup() {
    for tag in "${tmp_tags[@]:-}"; do
        [ -n "$tag" ] && git tag -d "$tag" >/dev/null 2>&1
    done
}
trap cleanup EXIT

run() {
    bash ./gradlew -q --console=plain :app:printVersion "$@" 2>&1
}

field() {
    sed -n "s/^$1=//p" <<<"$2" | head -n 1
}

check_ok() {
    local want_name=$1 want_code=$2
    shift 2
    local out status=0
    out=$(run "$@") || status=$?
    if [ "$status" -ne 0 ]; then
        echo "FAIL ($*): the build failed: $out"
        failures=$((failures + 1))
        return
    fi
    local name code
    name=$(field versionName "$out")
    code=$(field versionCode "$out")
    if [ "$name" = "$want_name" ] && [ "$code" = "$want_code" ]; then
        echo "ok   ($*): $name $code"
    else
        echo "FAIL ($*): got $name $code, wanted $want_name $want_code"
        failures=$((failures + 1))
    fi
}

check_rejected() {
    local out status=0
    out=$(run "$@") || status=$?
    if [ "$status" -eq 0 ]; then
        echo "FAIL ($*): accepted"
        failures=$((failures + 1))
    elif grep -q "Version '" <<<"$out"; then
        echo "ok   ($*): rejected"
    else
        echo "FAIL ($*): failed for another reason: $out"
        failures=$((failures + 1))
    fi
}

# Explicit names: build 0, even when the name is the nearest tag's own version
check_ok 1.1.6 1010600 -PCI_VERSION_NAME=1.1.6
check_ok 2.0.0 2000000 -PCI_VERSION_NAME=2.0.0
check_ok 1.2 1020000 -PCI_VERSION_NAME=1.2
check_ok 1.99.99 1999900 -PCI_VERSION_NAME=1.99.99
check_ok 1.2.3 1020300 -PCI_VERSION_NAME=v1.2.3

check_rejected -PCI_VERSION_NAME=1.100.0
check_rejected -PCI_VERSION_NAME=1.1.100
check_rejected -PCI_VERSION_NAME=1.1.6-rc1
check_rejected -PCI_VERSION_NAME=1
check_rejected -PCI_VERSION_NAME=abc
check_rejected -PCI_VERSION_NAME=2001.0.0

# Names taken from git
if [ "$(git rev-parse --is-shallow-repository)" = "false" ] && git rev-parse --verify -q HEAD~1 >/dev/null; then
    git -c user.name=ci -c user.email=ci@localhost tag -a -m test v77.0.1 HEAD~1 && tmp_tags+=(v77.0.1)
    since=$(git rev-list --count v77.0.1..HEAD)
    [ "$since" -gt 99 ] && since=99
    check_ok 77.0.1 $((77000100 + since))
    check_ok 77.0.1 77000100 -PCI_VERSION_NAME=77.0.1

    git tag -d v77.0.1 >/dev/null
    git tag v77.0.2 HEAD && tmp_tags+=(v77.0.2)
    check_ok 77.0.2 77000200
    check_ok 77.0.3 77000300 -PCI_VERSION_NAME=77.0.3
else
    echo "skip: the git-derived cases need a full clone with at least two commits"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures version rule check(s) failed"
    exit 1
fi
echo "All version rule checks passed"
