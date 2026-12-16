# Phase 10c notes: architecture README, demo script, resume bullets

## Goal
Finish the project with documents that explain it, demonstrate it and sell it, without overstating what was verified.

## What was built
- `docs/ARCHITECTURE.md`: system diagram, order saga sequence diagram, AI decision flow, per-service techniques, consistency, security, resilience, observability, frontend, run modes, verified / not verified, known limits. The three Mermaid diagrams were rendered with `mmdc` to check the syntax and the layout.
- `docs/DEMO_SCRIPT.md`: 10-minute script using existing smoke scripts and UI, with a "if something breaks live" section.
- `docs/RESUME_AND_INTERVIEW.md`: resume bullets with `[placeholders]` for every number that has to be measured, a 60-second pitch, a question table pointing to the phase notes, stories to prepare.
- Root `README.md` front page refreshed (status, module table, how the documents fit together).

## Decisions
- **No invented numbers anywhere.** Counts that were taken from the repository (9 services, 13 Maven modules, about 960 Java tests, 46 integration tests, 79 frontend tests) are labelled as written or passing accordingly; performance is left as placeholders to fill from `loadtest/RESULTS.md`.
- **The demo script says it is untested** against a running stack and tells the user to rehearse, because the Java services have never run.
- **Documents state the AI principle once** ("the model suggests, code decides, every failure has a fallback") and tie every feature back to it.

## Verified / not verified
| Item | Status |
|---|---|
| Mermaid diagrams render (3 of 3) | verified with mmdc, two checked visually |
| Counts (modules, tests, migrations) | taken from the repository with grep/find |
| Facts about each service | taken from the phase notes and code written in earlier phases; not re-run |
| Demo script commands and expected output | NOT verified (stack never ran) |
| Resume claims | true only after the user runs the project; the document says so |
| Any measured performance | none |

## Project finish line (what the user must do next)
1. `mvn verify`, send me every compile and test error. 2. `docker compose --profile apps up -d --build` and the smoke scripts in order. 3. Observability profile. 4. `loadtest/` runs, fill `loadtest/RESULTS.md`. 5. Rehearse `docs/DEMO_SCRIPT.md`. 6. Update the resume bullets with real numbers.
