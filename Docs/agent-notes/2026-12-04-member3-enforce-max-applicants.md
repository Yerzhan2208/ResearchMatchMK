# Member 3 — Enforce `Opportunity.maxApplicants` on submit (issue #47)

**Date:** 2026-12-04
**Author:** Member 3 (pipeline/) with the AI agent
**Branch:** `member3/adapters-seeder` (local)
**Status:** done

---

## Summary

- Fixed GitHub issue **#47** (`bug`): `maxApplicants` was stored and displayed but never enforced, so a
  student could apply past the cap and the count kept growing.
- The rule was implemented in `pipeline/RecruitmentPipeline.submit` per AGENTS.md §3.5 (recruitment rules
  live in `pipeline/`), **not** in the controller. The `ResearchMatchFacade` pass-through is unchanged.
- Rejection uses the existing `InvalidRequestException`, so the already-existing controller mapping returns
  HTTP `400` with a clear message — no controller change needed.
- Added boundary tests in `RecruitmentPipelineTest.Submit`; `mvn verify` is green with 100% line coverage on
  `RecruitmentPipeline`.

---

## 1. Behaviour

- Submitting to an opportunity whose live application count is already `>= maxApplicants` throws
  `InvalidRequestException` with `RecruitmentPipeline.OPPORTUNITY_FULL_MESSAGE`
  (`"This opportunity is no longer accepting applications"`), before any row is written and with **no**
  observer notification.
- Applying exactly up to the cap succeeds (a cap of `N` admits the `N`th application).
- `maxApplicants == null` stays uncapped.
- **Edge semantics:** the live count is every application **except `REJECTED`** ones, so a rejected
  candidate frees a seat. There is no `WITHDRAWN` status in `Application.Status`, so "not rejected" is the
  whole rule. The count is taken over `ApplicationRepository#findByOpportunityId` (repository stays frozen).

## 2. Files touched

| File | Change |
| --- | --- |
| `src/main/java/com/researchmatch/pipeline/RecruitmentPipeline.java` | Load the `Opportunity` once in `submit`; new `isFull(...)` check; new `OPPORTUNITY_FULL_MESSAGE` constant; javadoc updated. |
| `src/test/java/com/researchmatch/pipeline/RecruitmentPipelineTest.java` | Four new tests in `Submit`; default stub for `findByOpportunityId`; opportunity now has an id. |
| `docs/integration-contracts.md` | Documented the capacity rule + edge semantics under `RecruitmentPipeline`. Javadoc/contract clarification only, no signature change. |

No files outside Member 3's area were modified.

## 3. Verification (JDK 17 — the shell default `java` is 27, which breaks Mockito)

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn -o verify                       # BUILD SUCCESS
scripts/coverage.sh                 # RecruitmentPipeline 100% line / 100% branch
```

| Metric | Result |
| --- | --- |
| Tests | **498**, 0 failures |
| Line coverage | **100.00% (1776/1776)** |
| Branch coverage | **94.58% (681/720)**, gate ≥ 85% |
| `RecruitmentPipeline` | 100% line / 100% branch |

## 4. Follow-ups / open questions

1. **HTTP status 409 vs 400** — issue #47 suggests `409`/`400`. The current pipeline surface only has
   `InvalidRequestException` → `400`; returning `409` would need a new exception type in the FROZEN
   `config/` area plus a controller handler (Member 1 + Member 4). `400` with the explicit message was
   chosen to avoid cross-area changes. Decide as a group if `409` is preferred.
2. **Private-test file touch** — `RecruitmentPipelineTest` is Member 3's own test, edited here (in area).
3. **UI (#44 / #48)** — the applicant count / cap display is Member 4's area; this note only covers the
   backend enforcement.
