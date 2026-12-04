# Member 1 — bug register attribution fix

**Date:** 2026-12-04 · **Branch:** `main` (local only — not pushed) · **Area:** `Docs/bug-report-register.md`

## Why

The register's `Assignee` column records which member *owns* the affected package under `AGENTS.md` §2 — it
was being read as a record of who wrote the fix. Checking `git log` showed the two diverge badly.

## What the commit data actually says

```
PR     commit author    merged by
#28    Member 5        Yerzhan
#30    Member 5        Yerzhan
#31    Member 1        Yerzhan
#34    Member 4        Yerzhan
#35    Member 2        Yerzhan
#36    Member 1        Yerzhan
#50    Member 3        Aidyn (self)
#51-56 Member 1        Yerzhan          <- assigned to Member 4
#54    Member 2        m11ntt (self)
#66-73 Member 1        Yerzhan
```

- **Every commit in `9f0b77a..315b0cc` has one author: Member 1.** Member 4 committed nothing after round 1,
  though 13 of the 19 rounds-2/3/4 Issues were routed to their package.
- Rounds 2-4 fixed: **Member 1 17, Member 2 1, Member 3 1.**
- Across all rounds: Member 1 20, Member 4 5, Member 2 4, Member 5 2, Member 3 1.
- Round 1 *was* shared: `0xZgetsu` 9, `m11ntt` 8, `iamoidn` 5, `Yerzhan` 13 (two accounts), `rauaan` 2.

## How the register changed

- §4 tables gain an **Author (commit author)** column and a **Merged by** column; §2b/§2c headers change
  `Owner` -> `Routed to (owner)` plus a new **Commit author** column.
- New **§4b "Attribution: who actually fixed what"** with the assigned-vs-fixed table and the reasoning.
- New **§5.7** records that the merge history cannot evidence an independent second-member review: every PR
  except #50 and #54 was merged by Member 1 under an admin bypass, and #50/#54 were self-merged.
- §0 headline gains a row stating the real fix split.
- §7 rewritten: the old "Member 4 received 6 of 14" sentence repeated the routing-as-authorship error.

## Gotchas

- `git log --merges --grep` needs `-E` and a trailing `\b`, or `#5` matches `#50`-`#59`.
- Commit-author extraction must use `<merge>^1..<merge>` with `--no-merges`; a plain `--format=%an` on the
  merge commit returns the merger (usually Member 1), which would repeat the original mistake.
- Two author identities map to Member 1: `Yerzhan <yerzhan.panayev@icloud.com>` and
  `Yerzhan2208 <yerzhan.panayev@icloud.com>`.

## Open

- This change is **committed locally only**; the user asked not to push.
- #61 and #63 remain open (Member 3's area). See §2d — #63 must not be "fixed" by seeding
  `searchableByFaculty(true)`.
