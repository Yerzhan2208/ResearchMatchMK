# 2026-12-04 — Coverage-anchored fit score (issue #46)

**Status:** done (pending PR review)

## Summary

- Fixed #46: a student meeting every required and preferred skill scored only ~32 %, and 100 % was
  unreachable. Reproduced in a test first (32.4 % perfect match, 7.9 % Python only on seeded opportunity 1).
- New model: `totalScore = 0.90 * coverage + 0.10 * (0.70 * semantic + 0.30 * evidence)`; coverage weighs
  required skills 0.75 and preferred 0.25 (the only listed kind takes all the weight; no listed skills falls
  back to semantic similarity).
- Result on opportunity 1: perfect match ≥ 90 %, Python only ≈ 68–77 %, no skills ≤ 10 %. Similarity and
  verified evidence still break ties between equal coverage.
- Discovery feed shows "Meets X of Y skill requirements" under the fit score.

## Files touched

**Member 2 (`matching/`):**
- `ScoringWeights.java` — `TIE_BREAK`, `REQUIRED_SHARE`, `PREFERRED_SHARE`, `COVERAGE_LAYER`; Javadoc formula.
- `EvidenceScoreHandler.java` — records `"coverage"`; evidence scaled by `TIE_BREAK`; `coverage(...)` and
  `hasSkillRequirements(...)` helpers.
- `SemanticMatchHandler.java` — contribution scaled by `TIE_BREAK`; records the `"coverage"` fallback when
  the opportunity lists no skills.

**Member 4 (`controllers/`, `templates/`, approved by user):**
- `controllers/OpportunityMatchView.java` — `requirementsMet()` / `requirementsTotal()`.
- `templates/discover.html` — "Meets X of Y skill requirements" line (hidden when Y = 0).

**Docs:** `docs/integration-contracts.md` — Scoring model rewritten, layer table note, `scoring-2` row.

**Tests:** `ScoringScaleTest` (#46 cases pinned), `EvidenceScoreHandlerTest` (coverage helpers, null config),
`SemanticMatchHandlerTest`, `TfIdfSemanticSimilarityTest` (tie-break scaling), new
`OpportunityMatchViewTest`, `WebControllerSliceTest` (rendered line).

## Verification

- `mvn -o clean verify` → **669 tests, 0 failures**, BUILD SUCCESS, coverage checks met.
- `scripts/coverage.sh` → line **100 %**, branch **96.65 %**; `EvidenceScoreHandler`, `SemanticMatchHandler`,
  `OpportunityMatchView` at 100 % / 100 %.

## Follow-ups

- `ScoringWeights` branch gap (83 %) predates this change (negative-weight short-circuit sub-conditions).
- #44 (verified evidence not visible) still limits the evidence term in practice; it now only affects
  tie-breaks.

## Open questions for the group

- Ratify `scoring-2` (contract change, and the edits to Member 4's view/template).
- Are `0.75 / 0.25` and `TIE_BREAK = 0.10` the right calibration, or should they become config keys
  (requires a `SystemConfigManager` change by Member 1)?
