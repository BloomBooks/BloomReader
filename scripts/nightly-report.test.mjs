// Tests of the nightly report and of the suite runner's retry list: node --test scripts/nightly-report.test.mjs
import assert from "node:assert/strict";
import { test } from "node:test";
import { composeReport, parseJUnit, suiteResults } from "./nightly-report.mjs";
import { failedTests, runStoppedEarly, suites } from "./nightly-suite.mjs";

const junit = (...cases) =>
    `<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="s" tests="${cases.length}">\n${cases.join("\n")}\n</testsuite>`;
const passed = (cls, name) => `<testcase name="${name}" classname="${cls}" time="1.0"/>`;
const failed = (cls, name) =>
    `<testcase name="${name}" classname="${cls}" time="1.0">\n<failure message="boom">java.lang.AssertionError &amp; more</failure>\n</testcase>`;
const errored = (cls, name) => `<testcase name="${name}" classname="${cls}"><error>x</error></testcase>`;
const skipped = (cls, name) => `<testcase name="${name}" classname="${cls}"><skipped/></testcase>`;

const base = {
    outcomes: { BUILD: "success", UNIT_TESTS: "success", INSTRUMENTED_TESTS: "success" },
    branch: "master",
    runUrl: "https://github.com/BloomBooks/BloomReader/actions/runs/1",
    bloomPlayer: "2.24.0-alpha.3",
    timings: { "Run unit tests": 30, "Run instrumented tests": 150, total: 600 },
};

test("parseJUnit reads each test's class, name and status", () => {
    const tests = parseJUnit(
        junit(passed("a.B", "one"), failed("a.B", "two"), errored("a.C", "x&amp;y"), skipped("a.C", "four")),
    );
    assert.deepEqual(tests, [
        { classname: "a.B", name: "one", status: "passed" },
        { classname: "a.B", name: "two", status: "failed" },
        { classname: "a.C", name: "x&y", status: "failed" },
        { classname: "a.C", name: "four", status: "skipped" },
    ]);
});

test("a test that failed and then passed on the retry counts as passed, and is named", () => {
    const result = suiteResults([
        [junit(passed("a.B", "one"), failed("a.B", "two"))],
        [junit(passed("a.B", "two"))],
    ]);
    assert.deepEqual(result, { failed: 0, passed: 2, skipped: 0, retried: ['`a.B` › "two"'] });
});

test("a test that failed on both tries counts once, as failed", () => {
    const result = suiteResults([
        [junit(passed("a.B", "one"), failed("a.B", "two"))],
        [junit(failed("a.B", "two"))],
    ]);
    assert.deepEqual(result, { failed: 1, passed: 1, skipped: 0, retried: [] });
});

test("a suite with no test in its results has no results", () => {
    assert.equal(suiteResults([[]]), null);
});

test("a passing night", () => {
    const report = composeReport({
        ...base,
        results: {
            unit: [[junit(passed("u.T", "a"), passed("u.T", "b"))]],
            instrumented: [[junit(passed("i.T", "a"), skipped("i.T", "b"))]],
        },
    });
    assert.equal(
        report,
        [
            "✅ **Bloom Reader nightly run passed** on master · 10m 0s",
            "With bloom-player 2.24.0-alpha.3",
            "",
            "* ✅ Unit tests (JVM) - 2 passed (30s)",
            "* ✅ Instrumented tests (Android emulator) - 1 passed, 1 skipped (2m 30s)",
            "",
            "[The run](https://github.com/BloomBooks/BloomReader/actions/runs/1)",
        ].join("\n"),
    );
});

test("a failing night", () => {
    const report = composeReport({
        ...base,
        outcomes: { ...base.outcomes, INSTRUMENTED_TESTS: "failure" },
        results: {
            unit: [[junit(passed("u.T", "a"))]],
            instrumented: [[junit(passed("i.T", "a"), failed("i.T", "b"))], [junit(failed("i.T", "b"))]],
        },
    });
    assert.match(report, /^❌ \*\*Bloom Reader nightly run failed\*\* on master/);
    assert.match(report, /\* ❌ Instrumented tests \(Android emulator\) - 1 failed, 1 passed \(2m 30s\)/);
    assert.doesNotMatch(report, /Passed only on a retry/);
});

test("a night that passed only on a retry passes, and names the test", () => {
    const report = composeReport({
        ...base,
        results: {
            unit: [[junit(passed("u.T", "a"))]],
            instrumented: [[junit(passed("i.T", "a"), failed("i.T", "b"))], [junit(passed("i.T", "b"))]],
        },
    });
    assert.match(report, /^✅ \*\*Bloom Reader nightly run passed\*\*/);
    assert.match(report, /\* ✅ Instrumented tests \(Android emulator\) - 2 passed/);
    assert.match(report, /\nPassed only on a retry:\n\* `i\.T` › "b"\n/);
});

test("a build that failed says so, and the suites that did not run", () => {
    const report = composeReport({
        ...base,
        timings: {},
        outcomes: { BUILD: "failure", UNIT_TESTS: "skipped", INSTRUMENTED_TESTS: "skipped" },
        results: {},
    });
    assert.match(report, /^❌ \*\*Bloom Reader nightly run failed\*\* on master\n/);
    assert.match(report, /\* ❌ Build - failure\n\* ⏭️ Unit tests \(JVM\) - skipped\n\* ⏭️ Instrumented tests \(Android emulator\) - skipped/);
});

test("a suite that ran and left no results reads as failed", () => {
    const report = composeReport({
        ...base,
        outcomes: { ...base.outcomes, INSTRUMENTED_TESTS: "failure" },
        results: { unit: [[junit(passed("u.T", "a"))]] },
    });
    assert.match(report, /\* ❌ Instrumented tests \(Android emulator\) - no results file \(2m 30s\)/);
});

test("the runner retries each failed test once, in the form each suite's Gradle task takes", () => {
    const tests = failedTests([junit(failed("a.B", "two"), passed("a.B", "one")), junit(failed("a.B", "two"), errored("c.D", "e"))]);
    assert.deepEqual(tests, ["a.B#two", "c.D#e"]);
    assert.deepEqual(suites.unit.only(tests), ["--tests", "a.B.two", "--tests", "c.D.e"]);
    assert.deepEqual(suites.instrumented.only(tests), [
        "-Pandroid.testInstrumentationRunnerArguments.class=a.B#two,c.D#e",
    ]);
});

test("a first try whose instrumentation stopped at a crash is not tried again", () => {
    const crashed = `<testcase name="b" classname="i.T"><failure>Test failed to run to completion. Reason: 'Instrumentation run failed due to 'Process crashed.''. Check device logcat for details</failure></testcase>`;
    assert.equal(runStoppedEarly([junit(passed("i.T", "a"), crashed)]), true);
    assert.equal(runStoppedEarly([junit(passed("i.T", "a"), failed("i.T", "b"))]), false);
});

test("a night whose KVM step failed fails, though the instrumented tests were only skipped", () => {
    const report = composeReport({
        ...base,
        timings: {},
        outcomes: { BUILD: "success", KVM: "failure", UNIT_TESTS: "success", INSTRUMENTED_TESTS: "skipped" },
        results: { unit: [[junit(passed("u.T", "a"))]] },
    });
    assert.match(report, /^❌ \*\*Bloom Reader nightly run failed\*\*/);
    assert.match(report, /\* ❌ Enabling KVM for the emulator - failure\n/);
});

test("a night in which another step failed fails, though every suite passed", () => {
    const report = composeReport({
        ...base,
        outcomes: { ...base.outcomes, JOB: "failure" },
        results: { unit: [[junit(passed("u.T", "a"))]], instrumented: [[junit(passed("i.T", "a"))]] },
    });
    assert.match(report, /^❌ \*\*Bloom Reader nightly run failed\*\*/);
    assert.match(report, /\* ❌ Another step failed: see the run\n/);
});

test("a failed job whose failure a suite already shows gets no extra line", () => {
    const report = composeReport({
        ...base,
        outcomes: { ...base.outcomes, INSTRUMENTED_TESTS: "failure", JOB: "failure" },
        results: { unit: [[junit(passed("u.T", "a"))]], instrumented: [[junit(failed("i.T", "a"))], [junit(failed("i.T", "a"))]] },
    });
    assert.doesNotMatch(report, /Another step failed/);
});
