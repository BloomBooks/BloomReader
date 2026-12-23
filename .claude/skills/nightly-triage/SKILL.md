---
name: nightly-triage
description: Triage a nightly CI run of Bloom Reader and record each failure on its YouTrack card, tagged "Nightly Failure" — a comment on the card that already covers that test, moving it back to Ready For Work if it was closed or its fix did not hold, or a new card for a failure nobody has seen — then write a brief summary for the team. Use when asked to "investigate the nightly failure", "what was last night's failure?", "look at last night", "triage the nightlies", or "investigate recent nightly failures" in Bloom Reader.
---

# Nightly triage (Bloom Reader)

This is Bloom Reader's version of BloomDesktop's and bloom-player's nightly-triage skills
(`.claude/skills/nightly-triage/SKILL.md` in BloomBooks/BloomDesktop and BloomBooks/bloom-player).
They keep the same steps, so that the Greenhouse triages each repository's nightly runs in the same
way; what differs is the repository, the workflow's one job, its suites and its artifacts.

Every nightly failure has one YouTrack card, tagged **Nightly Failure**. The card is where everyone
sees which nightly failures have been looked at and where each one stands, and each night the test
fails again adds a comment to it. This skill keeps those cards up to date. It is triage, not
investigation: find out *what* failed and *whether a card already covers it*, take a first look,
and record that. Do not chase root causes, write fixes, or gather in-depth details here. That work
goes on the card and on a branch.

Talk to YouTrack as the `youtrack-api` skill says. Every comment and description starts with its
attribution line.

## The nightly run

`.github/workflows/nightly.yml` has one job, `nightly`, on ubuntu-latest. It installs the latest
bloom-player alpha (as an alpha build does), builds the alpha flavor's debug app and its test app,
then runs two suites, each in a step of its own:

| Suite | Step | Results in `nightly-test-results` |
| --- | --- | --- |
| Unit tests (JVM, `app/src/test`, Gradle `testAlphaDebugUnitTest`) | Run unit tests | `unit/try-1/`, and `unit/try-2/` when a test failed |
| Instrumented tests (`app/src/androidTest`, Gradle `connectedAlphaDebugAndroidTest`, on an API 34 Google APIs emulator) | Run instrumented tests | `instrumented/try-1/`, and `instrumented/try-2/` when a test failed |

Each try folder holds that try's Gradle results folder as it was: the JUnit files (`TEST-*.xml`, at
any depth) and, for the instrumented tests, each device's logcat, so a test that passed only on a
retry keeps the logs of its first, failed try. `bloom-player-version.txt` in the same artifact names the bloom-player that the run tested. The
instrumented tests play the books in `app/src/androidTest/assets/` through bloom-player in a
WebView, so a failure there can be bloom-player's as well as Bloom Reader's: say on the card which
bloom-player the run had.

`scripts/nightly-suite.mjs` runs each suite and then runs the tests that failed once more (try-2).
A test failed the night when it failed in both tries. A test that failed in try-1 and passed in
try-2 passed only on a retry, and the nightly's Slack report names it under "Passed only on a
retry". A first try that failed with no failing test in its results (the code did not compile, the
emulator did not start), or one whose instrumentation stopped at a crash ("Test failed to run to
completion"), is not tried again: after a crash, the tests that would have run later are in no
results file.

The `nightly-test-results` artifact is uploaded on every run and kept 14 days. When a step fails,
the `test-reports` artifact holds the Gradle HTML reports (`app/build/reports/tests`,
`app/build/reports/androidTests`) and `app/build/outputs/androidTest-results`, with each device's
logcat.

## 1. Find the runs to look at

Triage the run the developer names. When they name none, take the newest nightly run. The
Greenhouse Supervisor bot starts the nightly each night with `gh workflow run`, so a nightly run is
a run of `nightly.yml` on master whose event is `workflow_dispatch`:

```
gh run list --repo BloomBooks/BloomReader --workflow nightly.yml --branch master --limit 10 --json databaseId,createdAt,conclusion,headSha,attempt,event
```

A developer's own run of the workflow on master counts too.

A run that someone reran (`attempt` above 1) keeps its id, and `gh run list` and `gh run view` show
its latest attempt. Triage its first attempt: a pass on a rerun does not undo the first attempt's
failure. So for such a run, add `--attempt 1` to the `gh run view` commands of this step and step 2,
and take its conclusion from `gh run view <id> --repo BloomBooks/BloomReader --attempt 1 --json
conclusion`. (Step 7 compares the attempts in its own way.) Every attempt uploads its results
under the same artifact name, so a rerun's `nightly-test-results` may hold a later attempt's
results: for a rerun, skip the search for retried tests below, and name what failed from the first
attempt's failed steps alone.

Whether the run passed or failed, find the tests that passed only on a retry. Download the run's
`nightly-test-results` artifact (`gh run download <id> --repo BloomBooks/BloomReader --name
nightly-test-results --dir <folder>`) and list each test that has a `<failure>` or `<error>` in a
`try-1` file and passes in the suite's `try-2` files. Don't rely on the Slack report for them: a run
started without `post_report` has no report, and a failed step's log does not show a suite that
passed. Such a test did not fail the night, but it is a flaky test, and the no-flaky-tests rule
applies: give it a card as a failure (steps 3 and 4), saying that it passed only on a retry.

If the run passed, handle its flaky tests as above, close or comment on cards as step 7 says, and
stop.

## 2. For each failed run, name what failed

```
gh run view <id> --repo BloomBooks/BloomReader --json jobs        # the failed steps
gh run view <id> --repo BloomBooks/BloomReader --log-failed       # the failing steps' logs
```

- The report step's message (`* ✅` / `* ❌` lines) gives each suite's counts.
- Gradle names each failed test as `<class> > <method>[<device>] FAILED`, on both tries.
- The `<failure>` element of the test's `testcase` in the `try-2` file gives the exception and its
  stack.

Account for every step that `--json jobs` shows as failed, not only the failed tests: a step that
runs no test, such as the build, the emulator's start or the Slack post, fails the nightly too.
Each such failure gets a card like a failed test (steps 3 and 4), whose `**Test:**` line names the
job and the step, or the summary (step 5) says in one line why it needs none.

## 3. Find each failure's card

Every card has a `**Test:**` line naming each test it covers, as the test class and the method.
The line is usually in the description but can be in a comment, so read both; when a card has more
than one `**Test:**` line, the newest one is the one that counts. Search the tagged cards, closed
ones included, for the method's name, then for the class:

```
/issues?query=tag:%20%7BNightly%20Failure%7D%20%22<the method or class>%22&fields=idReadable,summary,description,comments(text,created),customFields(name,value(name))
```

A failure that is not tied to one test (a whole suite crashed, the build failed) has a card whose
`**Test:**` line names the suite, or the job and step; search for that.

When the tagged search finds nothing, search all BL cards for the test's name, because a developer
may have filed the failure as an ordinary bug. When an untagged card clearly covers the failure,
use it instead of making a new card: tag it Nightly Failure (POST `{"id":"104-289"}` to
`/issues/<id>/tags`), add the `**Test:**` line to its description after the attribution line if it
has none, and go on with it as below.

Then decide which of these it is. When the card is Closed, or its fix has merged and it is in Ready
For Testing, Waiting for build or Waiting for publish, it is one of the last three:

- **Seen again:** a card covers this test and it failed the same way. Comment on the card.
- **Same test, new symptom:** a card covers this test but it failed in a different way. Comment
  on the card with the new symptom. Make a new card only if the cause is clearly different.
- **The fix did not hold:** the nightly ran with the card's merged fix. Comment that the test failed
  again after the fix, and move the card back to Ready For Work (below). When step 7 closed the card,
  no fix was made: say instead that it failed again after the nightlies that closed it passed.
- **The nightly did not have the fix:** its commit is older than the card's merged fix, so the
  failure says nothing about the fix. Comment that, and leave the card's State as it is. A comment
  on a Closed card makes YouTrack move it to Incoming, so set such a card back to **Closed**
  afterwards.
- **New:** no card covers it. Make one (step 4).

**Whether a nightly had the fix:** a fix in Bloom Reader is in the nightly when the merge commit of
every merged pull request of this repository that the card links as its fix (`gh pr view <url>
--json mergeCommit`) is in the commit that the nightly ran: `git merge-base --is-ancestor <merge
commit> <headSha>` exits 0, after a `git fetch`. A fix in bloom-player is in the nightly when the
bloom-player version in `bloom-player-version.txt` is the first alpha published after that fix
merged, or a later one.

**Moving a card back to Ready For Work:** comment first, because a comment on a Closed card moves it
to Incoming. When the card has no Kanban Board, set one as for a new card (step 4), because YouTrack
refuses Ready For Work without it. Then set the State and clear the Assignee with one POST to
`/issues/<id>`. A card that is assigned to someone counts as theirs, so nobody else would take it
up; the comment names the person whom this takes off the card.

```
{"customFields":[
  {"name":"State","$type":"StateIssueCustomField","value":{"name":"Ready For Work"}},
  {"name":"Assignee","$type":"SingleUserIssueCustomField","value":null}]}
```

One cause can break several tests at once; give them one card and list each test on its
`**Test:**` line.

**A card that fails the nightly is no longer one to live with or close.** When you comment on, tag
or reopen a card whose Bot Recommendation is "Live with for now" or "Close", or whose Kanban Board
is "Issues We'll Live With for now", because its failure failed the nightly, clear Bot
Recommendation and, when it is on that board, move it to the current sprint of the Bloom Kanban
board (step 4), with one POST to `/issues/<id>`, and say so in the comment.

A first look means about one level down, no deeper: the exception and the source line from the
`<failure>` text, plus the test's report and logcat from `test-reports`:

```
gh run download <id> --repo BloomBooks/BloomReader -n test-reports -D <scratchpad folder>
```

Once a sentence or two describes the failure, stop there. Delete the downloaded artifacts when you
are done.

To see a failure on your own machine, with an emulator or a device that adb sees (set
`ANDROID_SERIAL` when it sees more than one), work in a throwaway worktree at the commit that the
run tested, so that the `yarn upgrade` changes no checkout of yours:

```
git fetch origin
git worktree add --detach <a short path outside the repo> <headSha>
cd <that path>/app && yarn install && yarn upgrade bloom-player@<the run's version> && cd ..
./gradlew copyBloomPlayerAssets
node scripts/nightly-suite.mjs instrumented <a folder outside the repo>     # or: unit
./gradlew connectedAlphaDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=<class>#<method>"   # one test
```

Then remove it with `git worktree remove --force <that path>` from the repo's own checkout.

## 4. Write it on the card

**A comment on an existing card** says which nightly failed, as a link to the run, and how:

```
Failed again in the 2026-12-23 Bloom Reader nightly ([run 43210987654](https://github.com/BloomBooks/BloomReader/actions/runs/43210987654)), the same way as before.
```

Add a sentence when the symptom is new, or when the first look found something that the card does
not say yet. Don't repeat what the card already says.

**A new card:**
- Summary: `Nightly (Bloom Reader): ` and then what fails, in a few plain words
  (`Nightly (Bloom Reader): the page slider no longer goes to the page where it is let go`).
- Type **Bug**, State **Incoming**, Reporter Name **Nightly Test Failure**, and Kanban Board the
  current sprint of the **Bloom Kanban** board, read from `/agiles?fields=name,currentSprint(name)`.
  Set them with a POST to the issue's `customFields`; Kanban Board is a
  `SingleVersionIssueCustomField`, and Reporter Name is a `SimpleIssueCustomField` whose value is
  the plain string. A command (`/commands`) can't set Kanban Board.
- The tag **Nightly Failure**: POST `{"id":"104-289"}` to `/issues/<id>/tags`. Don't tag through a
  command: `tag {Nightly Failure}` makes a new private tag named with the braces.
- Description, after the attribution line. Its first line names the Bloom Reader that the run
  tested: its version, `versionMajor`.`versionMinor` from `app/build.gradle` at the commit that the
  run tested (`git show <headSha>:app/build.gradle`; the patch number is set only when an app is
  published), the bloom-player version from `bloom-player-version.txt`, the branch, the commit as a
  link, and that commit's date
  (`gh api repos/BloomBooks/BloomReader/commits/<headSha> --jq .commit.committer.date`):

  ```
  **Found in** Bloom Reader 3.4 with bloom-player 2.23.0-alpha.9 (master, [bd7c11361e](https://github.com/BloomBooks/BloomReader/commit/<full sha>), 2026-12-21)

  **Test:** `org.sil.bloom.reader.PageSliderTest` › "tc195_tappingASpotOnThePageSliderGoesToThatPage"

  **Failed:** 2026-12-23 ([run 43013004427](https://github.com/BloomBooks/BloomReader/actions/runs/43013004427))

  <the assertion that failed, and what the first look shows, labelled as a first look>

  <what is not yet known>
  ```

Keep both brief. Do not paste stack traces or log dumps. Short identifiers (a test name, a commit)
are fine.

Also look at any open PR that a card links, and say on the card when its state has changed
(merged, closed).

## 5. Write a brief summary for the team

A triage that found something ends with a very short summary, which goes in the thread of the
nightly's own report in Slack's #bloom-team-developers, so the team sees that the night was looked
at. When a Greenhouse Worker runs this skill, the Greenhouse posts the summary there. When a
developer runs it, put the summary in your report so the developer can post it. If the run passed,
write no summary: the nightly's own report already says it passed.

Keep it to a few lines: `[Claude triage]` on a line of its own, then which run was covered, then
one line per failure saying whether it is new, seen again, failed again after its fix, or failed in
a run that did not have its fix yet, with a short name and its card. When step 7 leaves cards to
the testers, one last line names them. For example:

```
[Claude triage]
Last night's Bloom Reader run failed in one instrumented test, new: the page slider did not go to the tapped page. [BL-17099](https://issues.bloomlibrary.org/youtrack/issue/BL-17099)
```

No stack traces, no log excerpts.

## 6. Report

Tell the developer what each run showed, and which cards you commented on, moved back to Ready For
Work, made or closed. For each new or unexplained failure, say plainly that its cause is still open.
Whether and when to investigate it further is a separate decision, and it is the developer's.

Never present waiting to see whether a failure recurs as an option. A test that failed without a
code change to explain it is already flaky.

## 7. Close a card whose test has passed since

A card tagged Nightly Failure that is not resolved is closed when its test passed in every nightly
after the last one that failed it or could not show a pass, and there is at least one such nightly,
unless someone is at work on the card: it is In Progress, or a pull request that it links is open.
When its `**Test:**` line names several tests, every one of them must have passed in each of those
nightlies. A nightly that cannot show a pass is no failure, so it does not reopen anything; it only
means that the count of passing nightlies starts after it.

A nightly passed a test only when all of these hold:

- Its results in `nightly-test-results` name the test itself as passed in `try-1` of its suite.
  A test that failed in `try-1` and passed in `try-2` passed only on a retry, which is no pass. A
  test that was skipped, left out of the run, or missing from its results did not pass, and a run
  that succeeded does not count on its own. A nightly whose results have expired cannot show a
  pass.
- The `nightly` job finished on its own: in `gh run view <id> --json jobs`, its conclusion is
  `success` or `failure`, not `cancelled` or `timed_out`.
- The job was not rerun: compare it with `gh run view <id> --attempt 1 --json jobs`; when the job's
  id is the same, it ran once.
- The test is not marked to be skipped (`@Ignore`) in the commit that the nightly ran (its
  `headSha`).

Add a comment that names the run that failed and each later run in which the test passed, then set
the card's State to **Closed**. When the test fails again, step 3 moves the card back to Ready For
Work.

Do not close a card whose fix has merged while its State is **Ready For Testing** or **Waiting for
build**, even when its test has passed in every nightly that this step asks for: the testers close
it. Add the same comment, but end it by saying that this triage would close the card because its
test has passed, and leaves it open in case someone planned to test it. Skip the comment when the
card already has one like it from after its test last failed. The summary (step 5) names the cards
left to the testers, all in one line. A card in Waiting for publish is already resolved, so this
step does nothing with it.

## Limits

- Make or reopen cards only for nightly failures, as above. Don't make branches or fixes without
  asking.
- Close a card only as step 7 says. Any other card closes through the usual review and testing of
  its fix.
- Don't dispatch a CI run.
- Commit and push only as the developer directs.
- Never treat "it passed on a rerun" as an outcome. Passing in the nightlies after a failure closes
  a card only as step 7 says, and never recommend waiting for a failure to recur.
