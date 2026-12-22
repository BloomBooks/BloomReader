# Agent instructions for BloomReader

## Issue tracker

This project tracks work in **Bloom's YouTrack**. Ticket ids look like `BL-1234` and appear in
branch names and commit messages when a branch has a card. Agents talk to the tracker through the
**`youtrack-api`** skill (and its `youtrack-*` companions). A branch whose name carries no `BL-` id likely has no card and you can likely skip card-related steps for it.

## Nightly test run

`.github/workflows/nightly.yml` builds the alpha flavor with the latest bloom-player alpha and runs
both test suites: the JVM unit tests (`app/src/test`) and the instrumented tests
(`app/src/androidTest`) on an Android emulator. It publishes nothing. The Greenhouse Supervisor bot
starts it each night (`gh workflow run nightly.yml --repo BloomBooks/BloomReader --ref master -f
post_report=true`), and anyone can start it from the Actions tab. `scripts/nightly-suite.mjs` runs
each suite and tries its failed tests once more, and `scripts/nightly-report.mjs` posts a report of
every night, pass or fail, to Slack's #bloom-team-developers (tests:
`node --test scripts/nightly-report.test.mjs`).

Each failure is recorded on a YouTrack card tagged **Nightly Failure**, whose summary starts
"Nightly (Bloom Reader):", as the `nightly-triage` skill (`.claude/skills/nightly-triage/SKILL.md`)
says. The Greenhouse runs that skill on each night's run and posts what it found in the thread of
the night's Slack report.
