#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly BASE_COMMIT="${1:?sealed base commit is required}"
readonly RUN_ID="task1-$$"
readonly TEMP_ROOT="/tmp/opencode/ai-water-bar-$RUN_ID"
readonly LANE_A="$TEMP_ROOT/lane-a"
readonly LANE_B="$TEMP_ROOT/lane-b"
readonly INTEGRATION="$TEMP_ROOT/integration"
readonly BRANCH_A="qa/$RUN_ID-lane-a"
readonly BRANCH_B="qa/$RUN_ID-lane-b"
readonly BRANCH_INTEGRATION="qa/$RUN_ID-integration"
readonly EVIDENCE_DIR="$ROOT_DIR/.omo/evidence/task-1-ai-water-bar-android"

cleanup() {
    GIT_MASTER=1 git -C "$ROOT_DIR" worktree remove --force "$LANE_A" 2>/dev/null || true
    GIT_MASTER=1 git -C "$ROOT_DIR" worktree remove --force "$LANE_B" 2>/dev/null || true
    GIT_MASTER=1 git -C "$ROOT_DIR" worktree remove --force "$INTEGRATION" 2>/dev/null || true
    GIT_MASTER=1 git -C "$ROOT_DIR" branch -D "$BRANCH_A" "$BRANCH_B" "$BRANCH_INTEGRATION" 2>/dev/null || true
    GIT_MASTER=1 git -C "$ROOT_DIR" worktree prune
    rm -rf "$TEMP_ROOT"
}
trap cleanup EXIT

mkdir -p "$TEMP_ROOT" "$EVIDENCE_DIR"
GIT_MASTER=1 git -C "$ROOT_DIR" worktree add -b "$BRANCH_A" "$LANE_A" "$BASE_COMMIT"
GIT_MASTER=1 git -C "$ROOT_DIR" worktree add -b "$BRANCH_B" "$LANE_B" "$BASE_COMMIT"

(
    printf 'lane-a\n' >"$LANE_A/synthetic-lane-a.txt"
    GIT_MASTER=1 git -C "$LANE_A" add synthetic-lane-a.txt
    GIT_MASTER=1 git -C "$LANE_A" write-tree >"$TEMP_ROOT/lane-a.receipt"
    GIT_MASTER=1 git -C "$LANE_A" -c user.name='Task 1 QA' -c user.email='qa@example.invalid' \
        commit -m 'test: synthetic lane a' >/dev/null
) &
pid_a=$!
(
    printf 'lane-b\n' >"$LANE_B/synthetic-lane-b.txt"
    GIT_MASTER=1 git -C "$LANE_B" add synthetic-lane-b.txt
    GIT_MASTER=1 git -C "$LANE_B" write-tree >"$TEMP_ROOT/lane-b.receipt"
    GIT_MASTER=1 git -C "$LANE_B" -c user.name='Task 1 QA' -c user.email='qa@example.invalid' \
        commit -m 'test: synthetic lane b' >/dev/null
) &
pid_b=$!
wait "$pid_a"
wait "$pid_b"

[[ ! -e "$LANE_A/synthetic-lane-b.txt" && ! -e "$LANE_B/synthetic-lane-a.txt" ]]
[[ "$(cat "$TEMP_ROOT/lane-a.receipt")" == "$(GIT_MASTER=1 git -C "$LANE_A" rev-parse 'HEAD^{tree}')" ]]
[[ "$(cat "$TEMP_ROOT/lane-b.receipt")" == "$(GIT_MASTER=1 git -C "$LANE_B" rev-parse 'HEAD^{tree}')" ]]

GIT_MASTER=1 git -C "$ROOT_DIR" worktree add -b "$BRANCH_INTEGRATION" "$INTEGRATION" "$BASE_COMMIT"
GIT_MASTER=1 git -C "$INTEGRATION" -c user.name='Task 1 QA' -c user.email='qa@example.invalid' \
    merge --no-ff "$BRANCH_A" -m 'test: merge synthetic lane a' >/dev/null
GIT_MASTER=1 git -C "$INTEGRATION" -c user.name='Task 1 QA' -c user.email='qa@example.invalid' \
    merge --no-ff "$BRANCH_B" -m 'test: merge synthetic lane b' >/dev/null

timeout 900 "$INTEGRATION/gradlew" --no-daemon clean jvmTest testDebugUnitTest lintDebug assembleDebug assembleRelease \
    >"$EVIDENCE_DIR/isolation-aggregate.log" 2>&1

lane_a_tree="$(cat "$TEMP_ROOT/lane-a.receipt")"
lane_b_tree="$(cat "$TEMP_ROOT/lane-b.receipt")"
integration_tree="$(GIT_MASTER=1 git -C "$INTEGRATION" rev-parse 'HEAD^{tree}')"
jq -n \
    --arg base "$BASE_COMMIT" \
    --arg laneATree "$lane_a_tree" \
    --arg laneBTree "$lane_b_tree" \
    --arg integrationTree "$integration_tree" \
    '{schemaVersion:1, baseCommit:$base, laneATree:$laneATree, laneBTree:$laneBTree, crossInfluence:false, mergeStrategy:"--no-ff", aggregateExitCode:0, integrationTree:$integrationTree}' \
    >"$EVIDENCE_DIR/isolation.json"
printf 'WORKTREE_ISOLATION=PASS\n'
