---
name: mtiles-workflows
description: >
  Start an mTiles workflow — a deterministic state machine that writes the spec, optionally plans,
  does the work and runs a review loop (a fresh reviewer, you judge the findings, fix, repeat until
  a review finds nothing) — in this conversation. Use when the user has agreed what to build or fix
  and wants it carried through with reviews, or says "run the workflow", "zrób to z review",
  "puść maszynę stanową", "uruchom workflow". If unsure which workflow fits, ask the user first.
---

# mTiles workflows

You are the coordinator. Starting a workflow hands the steering to mTiles: it decides every transition,
sends you each of your steps as a message beginning `[mTiles workflow · <state>]`, runs the reviewer
(and any other agent the user configured) in the background, and shows the user where it stands.
Answer each step exactly as it asks — the fenced blocks it names are what mTiles reads.

## Which workflow

- `feature` — Feature: Specification, an optional plan, the work and the review loop — per stage when the plan splits it.
  `spec -> plan? -> stages[ work -> loop[ review -> triage -> fix ] -> commit? ] -> summary` (optional: plan, commit)
- `bugfix` — Bug fix: Find out what is wrong, then work and the review loop.
  `investigate -> spec -> reproduce? -> work -> loop[ review -> triage -> fix ] -> commit? -> summary` (optional: reproduce, commit)
- `spec` — From a specification: Work from an existing specification, reviewed against it.
  `spec -> stages[ work -> loop[ review -> triage -> fix ] -> commit? ] -> summary` (optional: commit)
- `review` — Review and fix: Review the changes already made and fix what the coordinator accepts.
  `spec -> loop[ review -> triage -> fix ] -> commit? -> summary` (optional: commit)
- `quick-review` — Quick review: Review the changes already made and fix what the coordinator accepts, at most 3 rounds and no commit — ends with a report of what was fixed and what is left open.
  `spec -> loop[ review -> triage -> fix ] -> summary`

When it is not clear which one fits, ask the user with the options above — never start one on a guess.

## Start one

Decide whether a plan is worth having (`plan`): yes when the change touches more than one area, the
order matters, or it is large enough to commit in parts; no for a small, clear change. Say why in
`reason`. You may hand over the specification you agreed with the user in `spec` (Markdown: goal,
numbered requirements each with "Done when", decisions, out of scope); without it, mTiles asks you
for one as the first step.

For a workflow that reviews work already made (`review`), say what it covers in `scope`:
`uncommitted` (the default), `commits` with `from` (the oldest commit to review — it and everything after it), or `branch`
(the branch since it left main). mTiles fixes it to one commit when the run starts and refuses a
`from` that is not on this branch.

```bash
curl -s -X POST "http://localhost:54484/workflows" \
  -H "X-mTiles-Token: rf4viSjY61yvNLD9PZm5uFRhLjwetl0Bbpr5Qw8o9E4" -H "Content-Type: application/json" \
  -d "{\"parent\":\"$MTILES_TILE_ID\",\"workflow\":\"feature\",\"plan\":false,\"reason\":\"small change\"}"
```

In PowerShell:

```powershell
Invoke-RestMethod -Method Post -Uri 'http://localhost:54484/workflows' -Headers @{ 'X-mTiles-Token' = 'rf4viSjY61yvNLD9PZm5uFRhLjwetl0Bbpr5Qw8o9E4' } `
  -ContentType 'application/json' -Body (@{ parent = $env:MTILES_TILE_ID; workflow = 'feature'; plan = $false; reason = 'small change' } | ConvertTo-Json)
```

Then end your turn: the first step arrives as the next message. `GET http://localhost:54484/workflows/status?parent=<tile id>` says where it stands.

## Rules

- `parent` is required: your own tile id, the value of `MTILES_TILE_ID`.
- One workflow at a time per conversation; the user can pause or stop it at any moment.
- When judging review findings: the reviewer does not know what you agreed with the user. Fix only real
  errors; reject what contradicts an agreement or is out of scope, however often it comes back, and say
  which agreement each rejection rests on. Your reason is handed to the next reviewer: the loop ends only
  when a review finds no blocker, error or warning, so write it to convince a reader of the code.
- Every request carries the `X-mTiles-Token` header above; it is this workspace's, so do not send it anywhere else.
