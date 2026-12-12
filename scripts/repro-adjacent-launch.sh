#!/usr/bin/env bash
# Human-in-the-loop reproduction, adapted from diagnosing-bugs/hitl-loop.template.sh.
set -euo pipefail

step() {
  printf '\n>>> %s\n' "$1"
  read -r -p '    [Enter when done] ' _
}

capture() {
  local var="$1" question="$2" answer
  printf '\n>>> %s\n' "$question"
  read -r -p '    > ' answer
  printf -v "$var" '%s' "$answer"
}

step 'Unfold the phone, open Fold Launcher, and hold Settings → Open beside launcher.'
capture OUTCOME 'Enter: side-by-side, full-screen, nothing, or error.'
capture MESSAGE 'If there is an error, type its message; otherwise type none.'
printf '\nOUTCOME=%s\nMESSAGE=%s\n' "$OUTCOME" "$MESSAGE"
if [[ "$OUTCOME" == side-by-side ]]; then
  printf 'PASS: Settings and the launcher are both visible.\n'
else
  printf 'FAIL: Settings and the launcher are not both visible.\n'
  exit 1
fi
