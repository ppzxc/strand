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

feature_definitions_complete() {
  local definition
  local name
  for definition in "$ROOT/.agents/skills/verify-strand/harness/"*.tests; do
    [ -f "$definition" ] || return 1
    name=${definition##*/}
    name=${name%.tests}
    [ -f "${definition%.tests}.contract" ] || return 1
    if [ "$name" != "all" ] && [ ! -f "$ROOT/.agents/skills/verify-strand/features/$name.md" ]; then
      return 1
    fi
  done
}

live_lock_is_refused() {
  local lock_dir="$ROOT/build/strand-verification/.drive.lock"
  local lock_id="test-lock-$$"
  local lock_evidence="$ROOT/build/strand-verification/$lock_id"
  local lock_scratch="${TMPDIR:-/tmp}/strand-verification/$lock_id"
  local output
  local status
  rm -rf "$lock_evidence" "$lock_scratch"
  mkdir "$lock_dir" 2>/dev/null || return 1
  printf 'other-run\n%s\n' "$$" >"$lock_dir/owner"
  output=$(STRAND_VERIFY_RUN_ID="$lock_id" "$HELPER" run connect-and-authenticate 2>&1)
  status=$?
  if [ "$status" -eq 2 ] \
    && printf '%s' "$output" | grep -q 'another verification drive is active' \
    && [ ! -e "$lock_scratch" ]; then
    rm -rf "$lock_dir" "$lock_evidence" "$lock_scratch"
    return 0
  fi
  rm -rf "$lock_evidence" "$lock_scratch"
  return 1
}

stale_lock_is_refused_then_cleaned() {
  local lock_dir="$ROOT/build/strand-verification/.drive.lock"
  local stale_id="test-stale-$$"
  local evidence_dir="$ROOT/build/strand-verification/$stale_id"
  local scratch_dir="${TMPDIR:-/tmp}/strand-verification/$stale_id"
  local dead_pid
  local status
  rm -rf "$lock_dir" "$evidence_dir" "$scratch_dir"
  mkdir -p "$lock_dir" "$evidence_dir"
  sleep 30 &
  dead_pid=$!
  kill "$dead_pid" 2>/dev/null
  wait "$dead_pid" 2>/dev/null
  printf '%s\n%s\n' "$stale_id" "$dead_pid" >"$lock_dir/owner"
  (
    source "$HELPER"
    RUN_ID="$stale_id"
    acquire_lock
  ) >/dev/null 2>&1
  status=$?
  if [ "$status" -eq 0 ]; then
    rm -rf "$lock_dir" "$evidence_dir" "$scratch_dir"
    return 1
  fi
  STRAND_VERIFY_RUN_ID="$stale_id" "$HELPER" cleanup >/dev/null 2>&1
  status=$?
  if [ "$status" -eq 0 ] && [ ! -e "$lock_dir" ]; then
    rm -rf "$lock_dir" "$evidence_dir" "$scratch_dir"
    return 0
  fi
  rm -rf "$lock_dir" "$evidence_dir" "$scratch_dir"
  return 1
}

incomplete_lock_is_refused() {
  local lock_dir="$ROOT/build/strand-verification/.drive.lock"
  local status
  rm -rf "$lock_dir"
  mkdir -p "$lock_dir"
  (
    source "$HELPER"
    RUN_ID="test-incomplete-$$"
    acquire_lock
  ) >/dev/null 2>&1
  status=$?
  rm -rf "$lock_dir"
  [ "$status" -ne 0 ]
}

launch_preserves_existing_evidence() {
  local launch_id="test-launch-$$"
  local evidence_dir="$ROOT/build/strand-verification/$launch_id"
  local scratch_dir="${TMPDIR:-/tmp}/strand-verification/$launch_id"
  local output
  local status
  rm -rf "$evidence_dir" "$scratch_dir"
  mkdir -p "$evidence_dir"
  printf 'keep\n' >"$evidence_dir/keep.txt"
  output=$(STRAND_VERIFY_RUN_ID="$launch_id" "$HELPER" launch 2>&1)
  status=$?
  if [ "$status" -eq 2 ] \
    && printf '%s' "$output" | grep -q 'already has evidence' \
    && [ -f "$evidence_dir/keep.txt" ]; then
    rm -rf "$evidence_dir" "$scratch_dir"
    return 0
  fi
  rm -rf "$evidence_dir" "$scratch_dir"
  return 1
}

check "helper is executable" test -x "$HELPER"

if [ ! -x "$HELPER" ]; then
  printf '1..%d\n' "$checks"
  exit 1
fi

check "help prints the public command contract" bash -c '"$1" --help 2>&1 | grep -q "^Usage:"' _ "$HELPER"
check "feature definitions are complete" feature_definitions_complete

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

lock_dir="$ROOT/build/strand-verification/.drive.lock"
if [ -e "$lock_dir" ]; then
  skip "drive lock handling" "a drive lock is already present"
else
  check "a live drive lock is refused without scratch leakage" live_lock_is_refused
  check "a stale drive lock is refused, then cleanup removes it" stale_lock_is_refused_then_cleaned
  check "an incomplete drive lock is refused" incomplete_lock_is_refused
  check "launch preserves existing evidence" launch_preserves_existing_evidence
fi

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