# Agent rules for twake-calendar-side-service

- Decisions: `docs/decisions.md`, mandatory. Search it before asking a question or proposing a change; record every decision there, in the commit that applies it (skill `twake-decisions`).
- `tmail-backend` submodule: pins the tmail version the CI builds against. Do not initialize it unless strictly needed, that is when the compilation fails because the tmail snapshots of `~/.m2` are incompatible with this project. How to: `docs/run/run-cli.md`. Never commit a change of its pinned commit by accident.
