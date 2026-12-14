#!/usr/bin/env bash
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../../.." && pwd)
HELPER="$ROOT/.agents/skills/verify-strand/scripts/strand-verify"
failures=0
checks=0

check() {
    local description=$1
    shift
    checks=$((checks + 1))
    if "$@" >/dev/null 2>&1; then
        printf 'ok %d - %s\n' "$checks" "$description"
    else
        printf 'not ok %d - %s\n' "$checks" "$description"
        failures=$((failures + 1))
    fi
}

check "helper is executable" test -x "$HELPER"

if [ -x "$HELPER" ]; then
    checks=$((checks + 1))
    if "$HELPER" --help 2>&1 | grep -q '^Usage:'; then
        printf 'ok %d - help prints the public command contract\n' "$checks"
    else
        printf 'not ok %d - help prints the public command contract\n' "$checks"
        failures=$((failures + 1))
    fi

    checks=$((checks + 1))
    invalid_output=$(STRAND_VERIFY_RUN_ID="test-invalid-$$" "$HELPER" run not-a-feature 2>&1)
    invalid_status=$?
    if [ "$invalid_status" -eq 2 ] && printf '%s' "$invalid_output" | grep -q 'unknown feature'; then
        printf 'ok %d - unknown features fail without running Gradle\n' "$checks"
    else
        printf 'not ok %d - unknown features fail without running Gradle\n' "$checks"
        failures=$((failures + 1))
    fi
    rm -rf "$ROOT/build/strand-verification/test-invalid-$$"

    checks=$((checks + 1))
    invalid_id_output=$(STRAND_VERIFY_RUN_ID='../../escape' "$HELPER" doctor 2>&1)
    invalid_id_status=$?
    if [ "$invalid_id_status" -eq 2 ] && printf '%s' "$invalid_id_output" | grep -q 'invalid run id'; then
        printf 'ok %d - run ids cannot escape the evidence directory\n' "$checks"
    else
        printf 'not ok %d - run ids cannot escape the evidence directory\n' "$checks"
        failures=$((failures + 1))
    fi

    checks=$((checks + 1))
    lock_id="test-lock-$$"
    lock_dir="$ROOT/build/strand-verification/.drive.lock"
    lock_evidence="$ROOT/build/strand-verification/$lock_id"
    lock_scratch="${TMPDIR:-/tmp}/strand-verification/$lock_id"
    rm -rf "$lock_dir" "$lock_evidence" "$lock_scratch"
    mkdir -p "$lock_dir"
    printf 'other-run\n%s\n' "$$" >"$lock_dir/owner"
    lock_output=$(STRAND_VERIFY_RUN_ID="$lock_id" "$HELPER" run connect-and-authenticate 2>&1)
    lock_status=$?
    if [ "$lock_status" -eq 2 ] \
        && printf '%s' "$lock_output" | grep -q 'another verification drive is active' \
        && [ ! -e "$lock_scratch" ]; then
        printf 'ok %d - a live drive lock is refused without scratch leakage\n' "$checks"
    else
        printf 'not ok %d - a live drive lock is refused without scratch leakage\n' "$checks"
        failures=$((failures + 1))
    fi
    rm -rf "$lock_dir" "$lock_evidence" "$lock_scratch"

    checks=$((checks + 1))
    cleanup_id="test-cleanup-$$"
    evidence_dir="$ROOT/build/strand-verification/$cleanup_id"
    scratch_dir="${TMPDIR:-/tmp}/strand-verification/$cleanup_id"
    mkdir -p "$evidence_dir" "$scratch_dir"
    printf 'proof\n' >"$evidence_dir/proof.txt"
    printf 'scratch\n' >"$scratch_dir/scratch.txt"
    STRAND_VERIFY_RUN_ID="$cleanup_id" "$HELPER" cleanup >/dev/null 2>&1
    cleanup_status=$?
    if [ "$cleanup_status" -eq 0 ] && [ -f "$evidence_dir/proof.txt" ] && [ ! -e "$scratch_dir" ]; then
        printf 'ok %d - cleanup removes scratch state and preserves evidence\n' "$checks"
    else
        printf 'not ok %d - cleanup removes scratch state and preserves evidence\n' "$checks"
        failures=$((failures + 1))
    fi
    rm -rf "$evidence_dir"

    checks=$((checks + 1))
    no_id_output=$(env -u STRAND_VERIFY_RUN_ID "$HELPER" cleanup 2>&1)
    no_id_status=$?
    if [ "$no_id_status" -eq 2 ] && printf '%s' "$no_id_output" | grep -q 'run id required'; then
        printf 'ok %d - cleanup requires an explicit run id\n' "$checks"
    else
        printf 'not ok %d - cleanup requires an explicit run id\n' "$checks"
        failures=$((failures + 1))
    fi
fi

printf '1..%d\n' "$checks"
if [ "$failures" -ne 0 ]; then
    printf '%d check(s) failed\n' "$failures" >&2
    exit 1
fi