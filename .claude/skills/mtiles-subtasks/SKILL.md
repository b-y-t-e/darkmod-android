---
name: mtiles-subtasks
description: >
  Run an independent review of your uncommitted changes in the background, in its own mTiles tab
  (a Spec tile), while you keep working; optionally it also fixes what it finds (up to 3 rounds). The
  result comes back to you as one message with a report file. Use whenever the user asks for a review
  in a separate tab, in the background or by another agent, or to review and fix — also in Polish:
  "review w osobnej zakładce", "sprawdź w tle", "przejrzyj i popraw", "niech ktoś to sprawdzi".
---

# mTiles sub-tasks

A sub-task is a review run by mTiles in a sub-tab of the tab you work in. It judges the uncommitted
changes in your working directory (narrowed to `scope` when given). When it ends, mTiles sends one
line into your conversation naming a report file under `.mtiles/subtasks/` — or, if you run in a
terminal, shows that line to the user. Do not poll in a loop; ask `GET /tasks/{id}` when the user says
it has finished or when you need the result to go on.

## Start one

```bash
curl -s -X POST "http://localhost:54484/tasks" \
  -H "X-mTiles-Token: rf4viSjY61yvNLD9PZm5uFRhLjwetl0Bbpr5Qw8o9E4" -H "Content-Type: application/json" \
  -d "{\"parent\":\"$MTILES_TILE_ID\",\"mode\":\"review\",\"title\":\"Review login\",\"request\":\"Check the login change\",\"scope\":[\"src/Login\"]}"
```

In PowerShell the id is `$env:MTILES_TILE_ID`:

```powershell
Invoke-RestMethod -Method Post -Uri 'http://localhost:54484/tasks' -Headers @{ 'X-mTiles-Token' = 'rf4viSjY61yvNLD9PZm5uFRhLjwetl0Bbpr5Qw8o9E4' } `
  -ContentType 'application/json' -Body (@{ parent = $env:MTILES_TILE_ID; mode = 'review'; title = 'Review login'; request = 'Check the login change' } | ConvertTo-Json)
```

Fields:

- `parent` (required): your own tile id, the value of the `MTILES_TILE_ID` environment variable. Without it the request is refused.
- `mode`: `review` (default) judges and changes nothing, in one pass; `fix` reviews, fixes what it
  finds in your working directory and reviews again.
- `title`: what the sub-tab is called (40 characters at most).
- `request` (send it): what the change was meant to do — the task you were given, in your own
  words, a sentence or two. The review judges the changes against it; without it, it can only guess
  the intent from the diff.
- `scope`: paths relative to the workspace to narrow the review to (files or directories, documents
  included), no spaces in them.
- `rounds`: for `fix`, how many review rounds it may take — 3 at most, which is also the default.
- `agent`: the name or id of an agent configured in mTiles to run it on.

The answer is `{"id": …, "status": "running"}`. `GET http://localhost:54484/tasks/{id}` says where it stands, and `GET http://localhost:54484/tasks` lists them.

## Rules

- It reviews uncommitted changes only: commit after it reports, not before. With nothing uncommitted
  in scope it ends at once as failed, saying so.
- While a `fix` sub-task runs it edits the same files you work on, so stop editing until it reports.
- A sub-task cannot start sub-tasks of its own, and one agent may have at most three running.
- Every request carries the `X-mTiles-Token` header above; it is this workspace's, so do not send it anywhere else.
