# 2026-12-04: requirements audit and the four audit fixes

## What this task did

Audited the application against `AGENTS.md` and `docs/integration-contracts.md` **on the packaged jar**
rather than on the tests, filed nine defects (#57-#65), then fixed the ones inside Member 4's area plus
the shared docs.

## PRs opened (all have `Closes #N`)

| PR | Closes | Summary |
| --- | --- | --- |
| #66 | #62 | `server.servlet.session.tracking-modes=cookie` - the first redirect no longer carries `;jsessionid=` |
| #67 | #65 | Removed the vestigial `UnsupportedOperationException` catch in `WebController#discover` |
| #68 | #60 | `saveStudent` bounds `academicYear` to 1-4; the form says `max="4"` |
| #69 | #59 | Only the unique-e-mail constraint maps to the duplicate-e-mail message; over-long names are rejected before the entity is touched |
| #70 | #64 | Register and verdict doc refreshed (rounds 2-3 and the audit round) |
| #71 | #57 | `POST /api/opportunities` requires the PROFESSOR view |
| #72 | #58 | `POST /api/applications`, `POST /api/profile/import`, `/apply`, `POST /profile` and `/profile/import` require the STUDENT view |

Reported, not edited (Member 3's `config/DataSeeder`): **#61** (intermittent duplicate-demo-student crash,
reproduced 3/6 cold starts) and **#63** (candidate view empty on a fresh checkout; the privacy rule must not
be relaxed to fix it). Both now carry the audit's reproduction notes.

## Things worth knowing for the next session

- **`mvn clean` fails while `java -jar target/researchmatch.jar` is running.** Kill it first.
- **The startup crash is real and intermittent.** It is #61, not tooling. If a live check suddenly gets no
  response, check the log for `Unique index ... STUDENT_PROFILES(EMAIL)` before blaming the test.
- **Controller unit tests now state their view** (`studentView()` / `professorView()` in `WebControllerTest`,
  `isStudentView` stub in the API test `setUp`s). Adding a test that posts to a student or professor
  endpoint without setting the view will get a 403 by design.
- **Real-session tests need a real cookie.** `MockMvc` with a `@SpringBootTest` context does not hand out a
  `JSESSIONID` for a plain POST, so the role-gate test uses `java.net.http.HttpClient` with a
  `CookieManager` (see `StudentEndpointsRequireStudentViewTest`). `SessionIdNotInUrlTest` uses the same idea.
- **Windows git gotchas hit this session:** `git commit -m` with a `"` inside the message breaks the shell
  (use `-F file`), and `Set-Content -Encoding UTF8` writes a BOM that ended up in a commit subject
  (write the message file with `[System.IO.File]::WriteAllText(..., UTF8Encoding($false))`).

## Not done

- **`CS3383_Week07_Tutorial (1).pptx` is still untracked** in the repo root. Decide whether to commit it or
  add it to `.gitignore`; see the earlier note for context.
- The 4 Dec audit did **not** touch `matching/`, `pipeline/`, `adapters/` or the seeder.
