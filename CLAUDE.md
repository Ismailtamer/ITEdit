@AGENTS.md

# Claude-specific rules

## Save tokens (Claude Pro limits are the budget)
- Start from the task ID in `docs/PHASE-1.md`. Read only the files that task names plus the files you change.
  Do not explore the whole repo or re-read files you already have.
- Filter command output: `./gradlew ... --console=plain -q 2>&1 | tail -40`, or grep for `e: |FAILED|error:`.
  Never paste full Gradle logs or full test XML.
- Prefer the JVM modules' tests (seconds) over full Android builds while iterating; let CI do `assembleRelease`.
- When a test fails, re-run only that test class (`--tests 'dev.itedit...ClassName'`).
- Use the `code-review` skill once before opening a PR and `simplify` only on files you changed.
  Do not run subagents or deep research unless the user asks.
- Keep this file and AGENTS.md short. New detail goes in the matching `docs/*.md`, not here.

## GitHub Action runs
- Triggered by `@claude` in issues/PRs. Work on a branch, open a PR, never push to `main` directly.
