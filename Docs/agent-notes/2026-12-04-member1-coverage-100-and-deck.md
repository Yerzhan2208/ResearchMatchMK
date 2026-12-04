# Member 1 — 100% line coverage and presentation update

**Date:** 2026-12-04 · **Branch:** `main` · **Area:** `Source/src/test/.../controllers/`, deck, `Release/`

## Goal

Close the last 0.34% of line coverage (99.66% -> 100%), then update the coverage slide in
`Group_22_Presentation.pptx` to match.

## What was uncovered

Nine lines across four classes, every one a defensive guard that the happy-path and
single-fault tests could not reach:

| Class | Lines | Guard |
| --- | --- | --- |
| `WebController` | 166–167 | `POST /apply` from the professor view |
| `WebController` | 256–257 | profile POST omitting `hoursPerWeek` / `githubUsername` |
| `WebController` | 274–275 | `saveProfile` surfacing an expected domain failure |
| `WebController` | 351, 480 | `candidateSkillMap` / `filterCandidates` null-list guards (private) |
| `ResearchMatchFacade` | 209 | non-blank verified skill passing the filter (already covered; false positive) |
| `MvcErrorAdvice` | 31 | `handleForbidden` (403) had no test at all |
| `ProfileValidation` | 48 | self-referencing cause chain |

## Changes

- **New** `controllers/WebControllerGuardCoverageTest` — apply refusal, omitted optional
  profile fields, expected domain failure, and both private helpers via reflection.
- **`controllers/MvcErrorAdviceTest`** — added `forbiddenRenders403ErrorView`.
- Nothing in `matching/`, `pipeline/`, `adapters/`, `factory/`, `models/` or `repository/`
  was touched, so no other member's tests or code moved.

## Result

```
mvn clean verify  ->  BUILD SUCCESS, 779 tests (was 770)
LINE          2,084/2,084 = 100%     (was 2,077/2,084 = 99.66%)
BRANCH          965/998   = 96.69%   (was 960/998   = 96.19%)
INSTRUCTION   8,857/8,864 = 99.92%   (was 99.65%)
METHOD          551/551   = 100%
CLASS            71/71    = 100%
```

The 33 remaining misses are all defensive guards: matching 10, adapters 10, controllers 13.

## Deck

Slide 21 rewrote its four stat callouts, the breakdown line and the trend line; its embedded
JaCoCo screenshot was regenerated from the current `jacoco.xml` (the old PNG still showed
1,856 lines). Stale test counts were corrected on slides 1, 4, 20 and 26. Speaker notes 21
still claimed "1,856 lines … 772 of 802 … 647 tests" — rewritten. Notes 6 and 20 updated to 779.

Rendered every slide through PowerPoint for visual QA; `validate.py --original` passes.

## Gotchas worth recording

- **JaCoCo line vs. lambda.** Per-line rows can show a partial `mi` on a lambda body while the
  *class* LINE counter reports 0 missed. Trust the class/package counters, not the per-line rows.
- **The `docs/` -> `Docs/` case rename** left the git index inconsistent with NTFS for
  `Docs/verdict-member2-member5.md`, which showed as deleted while `Get-ChildItem` still listed
  it (a shell artefact). `[System.IO.Directory]::GetFiles` gave the truth; `git checkout -- <path>`
  restored it.
- **Rendering PowerPoint slides** works here via the `PowerPoint.Application` COM object
  (`Slides.Item(n).Export(path,"PNG",w,h)`). LibreOffice is not installed and the pptx skill's
  `thumbnail.py` / `soffice.py` need `socket.AF_UNIX`, so a grid thumbnail is not available on
  Windows.
- **Don't name a scratch script `inspect.py`** — it shadows the stdlib module and breaks `PIL`.

## Open items (not mine to close)

- `AGENTS.md` §5 asks for 100% branch too; 96.69% needs other members' tests.
- `origin/member3/pipeline-adapters` is still unmerged and redundant.
