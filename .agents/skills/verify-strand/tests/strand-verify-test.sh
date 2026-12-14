#!/usr/bin/env bash
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../../.." && pwd)
HELPER="$ROOT/.agents/skills/verify-strand/scripts/strand-verify"
failures=0
checks=0

record() {
  local description=$1
  local status=$2
  checks=$((checks + 1))
  if [ "$status" -eq 0 ]; then
    printf 'ok %d - %s\n' "$checks" "$description"
  else
    printf 'not ok %d - %s\n' "$checks" "$description"
    failures=$((failures + 1))
  fi
}

check() {
  local description=$1
  shift
  "$@" >/dev/null 2>&1
  record "$description" "$?"
}

skip() {
  local description=$1
  local reason=$2
  checks=$((checks + 1))
  printf 'ok %d - %s # SKIP %s\n' "$checks" "$description" "$reason"
}

check "helper is executable" test -x "$HELPER"

if [ ! -x "$HELPER" ]; then
  printf '1..%d\n' "$checks"
  exit 1
fi

check "help prints the public command contract" bash -c '"$1" --help 2>&1 | grep -q "^Usage:"' _ "$HELPER"

invalid_output=$(STRAND_VERIFY_RUN_ID="test-invalid-$$" "$HELPER" run not-a-feature 2>&1)
invalid_status=$?
if [ "$invalid_status" -eq 2 ] && printf '%s' "$invalid_output" | grep -q 'unknown feature'; then
  record "unknown features fail without running Gradle" 0
else
  record "unknown features fail without running Gradle" 1
fi
rm -rf "$ROOT/build/strand-verification/test-invalid-$$"

invalid_id_output=$(STRAND_VERIFY_RUN_ID='../../escape' "$HELPER" doctor 2>&1)
invalid_id_status=$?
if [ "$invalid_id_status" -eq 2 ] && printf '%s' "$invalid_id_output" | grep -q 'invalid run id'; then
  record "run ids cannot escape the evidence directory" 0
else
  record "run ids cannot escape the evidence directory" 1
fi

lock_id="test-lock-$$"
lock_dir="$ROOT/build/strand-verification/.drive.lock"
lock_evidence="$ROOT/build/strand-verification/$lock_id"
lock_scratch="${TMPDIR:-/tmp}/strand-verification/$lock_id"
rm -rf "$lock_evidence" "$lock_scratch"
mkdir -p "$ROOT/build/strand-verification"
if [ -e "$lock_dir" ]; then
  skip "a live drive lock is refused without scratch leakage" "a drive lock is already present"
elif mkdir "$lock_dir" 2>/dev/null; then
  printf 'other-run\n%s\n' "$$" >"$lock_dir/owner"
  lock_output=$(STRAND_VERIFY_RUN_ID="$lock_id" "$HELPER" run connect-and-authenticate 2>&1)
  lock_status=$?
  if [ "$lock_status" -eq 2 ] \
    && printf '%s' "$lock_output" | grep -q 'another verification drive is active' \
    && [ ! -e "$lock_scratch" ]; then
    record "a live drive lock is refused without scratch leakage" 0
  else
    record "a live drive lock is refused without scratch leakage" 1
  fi
  if [ -f "$lock_dir/owner" ] \
    && [ "$(sed -n '1p' "$lock_dir/owner")" = "other-run" ] \
    && [ "$(sed -n '2p' "$lock_dir/owner")" = "$$" ]; then
    rm -rf "$lock_dir"
  fi
else
  skip "a live drive lock is refused without scratch leakage" "could not create a test lock"
fi
rm -rf "$lock_evidence" "$lock_scratch"

cleanup_id="test-cleanup-$$"
evidence_dir="$ROOT/build/strand-verification/$cleanup_id"
scratch_dir="${TMPDIR:-/tmp}/strand-verification/$cleanup_id"
rm -rf "$evidence_dir" "$scratch_dir"
mkdir -p "$evidence_dir" "$scratch_dir"
printf 'proof\n' >"$evidence_dir/proof.txt"
printf 'scratch\n' >"$scratch_dir/scratch.txt"
STRAND_VERIFY_RUN_ID="$cleanup_id" "$HELPER" cleanup >/dev/null 2>&1
cleanup_status=$?
if [ "$cleanup_status" -eq 0 ] && [ -f "$evidence_dir/proof.txt" ] && [ ! -e "$scratch_dir" ]; then
  record "cleanup removes scratch state and preserves evidence" 0
else
  record "cleanup removes scratch state and preserves evidence" 1
fi
rm -rf "$evidence_dir"

no_id_output=$(env -u STRAND_VERIFY_RUN_ID "$HELPER" cleanup 2>&1)
no_id_status=$?
if [ "$no_id_status" -eq 2 ] && printf '%s' "$no_id_output" | grep -q 'run id required'; then
  record "cleanup requires an explicit run id" 0
else
  record "cleanup requires an explicit run id" 1
fi

printf '1..%d\n' "$checks"
if [ "$failures" -ne 0 ]; then
  printf '%d check(s) failed\n' "$failures" >&2
  exit 1
fi