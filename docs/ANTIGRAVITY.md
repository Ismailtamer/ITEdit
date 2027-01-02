# Antigravity as the alternative builder

In the Home bell, "Built by" picks Claude (default) or Antigravity. Claude requests are issues containing `@claude`, which starts `.github/workflows/claude.yml`.
Antigravity requests are issues labelled `antigravity` with no `@claude`, so only one builder starts.

Antigravity has no GitHub issue trigger of its own (docs: migration/jules). Two ways to start it:
1. **Scheduled automation (no secret, included in Google AI Pro):** in Antigravity create an Automation with the prompt below. Builds start on its schedule, not instantly.
2. **Headless `agy -p` in GitHub Actions:** starts at once but needs `GEMINI_API_KEY` or Google Cloud credentials as a repo secret. Not set up; needs Ismail's choice.

Automation prompt:
> Repo Ismailtamer/ITEdit. List open issues labelled `antigravity` that have no linked pull request. For each one, read AGENTS.md, build the feature on a new branch `antigravity/<issue-number>`, open a pull request against main that says "Closes #<issue>", and comment the PR link on the issue. Never push to main. Do not touch issues without the label.
