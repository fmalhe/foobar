#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REGRESSION_SRC="$ROOT_DIR/ci-regression/RegressedWalletClient.java"
REGRESSION_DST="$ROOT_DIR/foobar-service/src/main/java/com/foobar/wallet/client/RegressedWalletClient.java"
PATCH_FILE="$ROOT_DIR/foobar-service/target/rewrite/rewrite.patch"

cleanup() {
    rm -f "$REGRESSION_DST"
}
trap cleanup EXIT

cd "$ROOT_DIR"

echo "==> Step 1: Verify clean codebase passes rewrite:dryRun with failOnDryRunResults=true"
mvn -B -pl foobar-service rewrite:dryRun -DfailOnDryRunResults=true

echo "==> Step 2: Introduce deliberate RestTemplate regression ($REGRESSION_DST)"
cp "$REGRESSION_SRC" "$REGRESSION_DST"

echo "==> Step 3: Verify rewrite:dryRun -DfailOnDryRunResults=true FAILS on regression"
set +e
mvn -B -pl foobar-service rewrite:dryRun -DfailOnDryRunResults=true
DRY_RUN_EXIT=$?
set -e

if [[ $DRY_RUN_EXIT -eq 0 ]]; then
    echo "ERROR: Expected rewrite:dryRun -DfailOnDryRunResults=true to fail on regression, but it exited 0!" >&2
    exit 1
fi

echo "==> Regression caught cleanly (exit code: $DRY_RUN_EXIT)."
if [[ -f "$PATCH_FILE" ]]; then
    echo "==> Generated patch preview ($PATCH_FILE):"
    head -n 35 "$PATCH_FILE"
fi

echo "==> Step 4: Cleanup runs via trap; verify clean codebase passes again"
rm -f "$REGRESSION_DST"
mvn -B -pl foobar-service rewrite:dryRun -DfailOnDryRunResults=true
echo "==> Done: CI regression verification succeeded."
