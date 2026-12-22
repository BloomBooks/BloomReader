// Composes the Slack report of Bloom Reader's nightly run (.github/workflows/nightly.yml), in the
// same form as BloomDesktop's and bloom-player's nightly reports: a headline that says how the night
// went, one line per suite with its counts and time, the tests that passed only on a retry, and a
// link to the run. The Greenhouse finds the report in #bloom-team-developers by that link, and posts
// its triage of the run in the report's thread. (Adapted from bloom-player's
// scripts/nightly-report.mjs.)
//
//   node scripts/nightly-report.mjs <results folder>
//   node scripts/nightly-report.mjs --post      (posts $CONTENT to Slack)
//
// It reads each suite's JUnit files from <results folder>/<suite>/try-1 and try-2, at any depth, as
// scripts/nightly-suite.mjs leaves them: a test that failed in try-1 and passed in try-2 passed only
// on a retry. The suites' step outcomes, the bloom-player version, the run's link and the branch come
// from the environment (see main). With GH_TOKEN, API_URL, REPO, RUN_ID and JOB_NAME set, it reads
// the steps' timings from GitHub's jobs API. It prints the message, and appends it to $GITHUB_OUTPUT
// as `content` when that is set.
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

/** The suites, in the order the workflow runs them. `step` is the name of the workflow step that
 * runs the suite (its timing is read by that name), `outcomeVariable` the environment variable that
 * holds that step's outcome, and `folder` the suite's folder in the results folder. */
const suites = [
    {
        label: "Unit tests (JVM)",
        step: "Run unit tests",
        outcomeVariable: "UNIT_TESTS",
        folder: "unit",
    },
    {
        label: "Instrumented tests (Android emulator)",
        step: "Run instrumented tests",
        outcomeVariable: "INSTRUMENTED_TESTS",
        folder: "instrumented",
    },
];

const glyphs = {
    success: "✅",
    failure: "❌",
    skipped: "⏭️",
    cancelled: "🚫",
};

const unescapeXml = (text) =>
    text
        .replaceAll("&lt;", "<")
        .replaceAll("&gt;", ">")
        .replaceAll("&quot;", '"')
        .replaceAll("&apos;", "'")
        .replaceAll("&amp;", "&");

/** The tests in a JUnit file's text, each as {classname, name, status}, where status is "passed",
 * "failed" (a <failure> or an <error>) or "skipped". */
export function parseJUnit(xml) {
    const tests = [];
    const testcase = /<testcase\b([^>]*?)(?:\/>|>([\s\S]*?)<\/testcase>)/g;
    for (const [, attributes, body = ""] of xml.matchAll(testcase)) {
        const attribute = (name) =>
            unescapeXml(new RegExp(`\\b${name}="([^"]*)"`).exec(attributes)?.[1] ?? "");
        const status = /<(failure|error)\b/.test(body)
            ? "failed"
            : /<skipped\b/.test(body)
              ? "skipped"
              : "passed";
        tests.push({ classname: attribute("classname"), name: attribute("name"), status });
    }
    return tests;
}

/** A suite's outcome over its tries. `tries` holds, for each try in order, the texts of its JUnit
 * files. A test's status is that of the last try that ran it, and a test that failed in an earlier
 * try and passed in a later one passed only on a retry. Returns null when the first try left no
 * test at all, which is how a suite that reported nothing must read. */
export function suiteResults(tries) {
    const status = new Map();
    const retried = [];
    tries.forEach((xmlTexts, index) => {
        for (const xml of xmlTexts) {
            for (const test of parseJUnit(xml)) {
                const key = `${test.classname}#${test.name}`;
                if (index > 0 && status.get(key) === "failed" && test.status === "passed") {
                    retried.push(`\`${test.classname}\` › "${test.name}"`);
                }
                status.set(key, test.status);
            }
        }
    });
    if (status.size === 0) return null;
    const counts = { failed: 0, passed: 0, skipped: 0 };
    for (const s of status.values()) counts[s]++;
    return { ...counts, retried };
}

/** "2m 5s", or "45s". Rounds to whole seconds before splitting, so 119.6 s reads "2m 0s". */
function formatDuration(seconds) {
    const whole = Math.round(seconds);
    return whole >= 60 ? `${Math.floor(whole / 60)}m ${whole % 60}s` : `${whole}s`;
}

function formatOutcome(label, outcome) {
    // An empty outcome means the step's condition was never evaluated: the job stopped before it.
    const said = outcome || "did not run";
    return `${glyphs[said] ?? "❓"} ${label} - ${said}`;
}

/** One suite's line. A suite that ran shows its counts, which say more than "failure"; one that
 * left no readable results reads as failed, so the night cannot look good while it is red. */
function formatSuite(label, outcome, results, seconds) {
    // No timing for a suite that never ran: GitHub reports a skipped step as starting and ending at
    // once, which would read "(0s)".
    if (!outcome || outcome === "skipped" || outcome === "cancelled") {
        return formatOutcome(label, outcome);
    }
    const time = seconds == null ? "" : ` (${formatDuration(seconds)})`;
    if (!results) return `${glyphs.failure} ${label} - no results file${time}`;
    const parts = [];
    if (results.failed > 0) parts.push(`${results.failed} failed`);
    parts.push(`${results.passed} passed`);
    if (results.skipped > 0) parts.push(`${results.skipped} skipped`);
    if (outcome === "failure" && results.failed === 0) {
        parts.push("reported failure with no failing test");
    }
    const glyph = results.failed > 0 ? glyphs.failure : (glyphs[outcome] ?? "❓");
    return `${glyph} ${label} - ${parts.join(", ")}${time}`;
}

/** The whole message. `outcomes` maps each suite's outcomeVariable, BUILD and KVM (the step that
 * opens KVM to the emulator) to its step's outcome, and JOB to the job's status so far (`job.status`);
 * `results` maps each suite's folder to its tries (see suiteResults), absent when it left none;
 * `timings` maps step names to seconds, with `total` the whole job's time. */
export function composeReport({ outcomes, results, timings = {}, branch, runUrl, bloomPlayer }) {
    const lines = [];
    // The build and KVM are prerequisites, not suites, so each gets a line only when it is why the
    // suites below have nothing to say. KVM is enabled only after a build that succeeded.
    if (outcomes.BUILD !== "success") lines.push(formatOutcome("Build", outcomes.BUILD));
    else if (outcomes.KVM && outcomes.KVM !== "success")
        lines.push(formatOutcome("Enabling KVM for the emulator", outcomes.KVM));
    const retried = [];
    for (const suite of suites) {
        const tries = results[suite.folder];
        const suiteResult = tries ? suiteResults(tries) : null;
        lines.push(
            formatSuite(
                suite.label,
                outcomes[suite.outcomeVariable],
                suiteResult,
                timings[suite.step],
            ),
        );
        if (suiteResult) retried.push(...suiteResult.retried);
    }

    // A step that is no suite and no prerequisite (an upload) can fail the job too; the night must
    // not read as passed then.
    if (outcomes.JOB === "failure" && !lines.some((line) => line.startsWith(glyphs.failure))) {
        lines.push(`${glyphs.failure} Another step failed: see the run`);
    }
    const cancelled = Object.values(outcomes).includes("cancelled");
    const anyFailed = lines.some((line) => line.startsWith(glyphs.failure));
    const headline = cancelled
        ? "🚫 **Bloom Reader nightly run cancelled**"
        : anyFailed || outcomes.BUILD !== "success"
          ? "❌ **Bloom Reader nightly run failed**"
          : "✅ **Bloom Reader nightly run passed**";
    const elapsed = timings.total == null ? "" : ` · ${formatDuration(timings.total)}`;

    const message = [`${headline} on ${branch}${elapsed}`];
    if (bloomPlayer) message.push(`With bloom-player ${bloomPlayer}`);
    message.push("", ...lines.map((l) => `* ${l}`));
    if (retried.length > 0) {
        message.push("", "Passed only on a retry:", ...retried.map((t) => `* ${t}`));
    }
    message.push("", `[The run](${runUrl})`);
    return message.join("\n");
}

/** Each step's time in seconds, by name, and the job's time to its last finished step as `total`,
 * from GitHub's jobs API. Returns {} when it cannot read them: a report without timings still says
 * what broke. */
async function readTimings() {
    const { GH_TOKEN, API_URL, REPO, RUN_ID, JOB_NAME } = process.env;
    if (!GH_TOKEN || !API_URL || !REPO || !RUN_ID || !JOB_NAME) return {};
    try {
        const response = await fetch(
            `${API_URL}/repos/${REPO}/actions/runs/${RUN_ID}/jobs?filter=latest&per_page=100`,
            {
                headers: {
                    Authorization: `Bearer ${GH_TOKEN}`,
                    Accept: "application/vnd.github+json",
                },
            },
        );
        if (!response.ok) throw new Error(`the jobs API answered ${response.status}`);
        const job = (await response.json()).jobs.find((j) => j.name === JOB_NAME);
        if (!job) throw new Error(`no job named ${JOB_NAME}`);
        return stepTimings(job);
    } catch (error) {
        console.error(`Could not read step timings, continuing without them: ${error}`);
        return {};
    }
}

/** Each finished step's time in seconds, by name, and `total`, from the job's start to the end of
 * its last finished step (this report runs in the job, which has not finished yet). */
function stepTimings(job) {
    const timings = {};
    let lastEnded = null;
    for (const step of job.steps ?? []) {
        if (!step.started_at || !step.completed_at) continue;
        const ended = Date.parse(step.completed_at);
        timings[step.name] = (ended - Date.parse(step.started_at)) / 1000;
        if (lastEnded == null || ended > lastEnded) lastEnded = ended;
    }
    if (job.started_at && lastEnded != null) {
        timings.total = (lastEnded - Date.parse(job.started_at)) / 1000;
    }
    return timings;
}

/** Each suite's tries, as composeReport takes them, from the results folder. */
function readResults(folder) {
    const results = {};
    for (const suite of suites) {
        const tries = [];
        for (const name of ["try-1", "try-2"]) {
            const tryFolder = path.join(folder, suite.folder, name);
            if (!fs.existsSync(tryFolder)) break;
            tries.push(
                fs
                    .readdirSync(tryFolder, { recursive: true })
                    .filter((file) => file.endsWith(".xml"))
                    .map((file) => fs.readFileSync(path.join(tryFolder, file), "utf8")),
            );
        }
        if (tries.length > 0) results[suite.folder] = tries;
    }
    return results;
}

/** The chat.postMessage body for #bloom-team-developers (private, so named by its id). Slack's
 * `markdown` block renders the report's Markdown as written, `text` is what a notification shows,
 * and link previews are off: a preview of the run would be taller than the report. */
function slackBody(content) {
    return {
        channel: "C0CE75BEJTU", // bloom-team-developers
        text: content,
        blocks: [{ type: "markdown", text: content }],
        unfurl_links: false,
        unfurl_media: false,
    };
}

/** Posts CONTENT as the Bloom bot, with the organization secret BLOOM_SLACK_BOT_TOKEN (the "Bloom
 * bot" Slack app's Bot User OAuth Token, a member of the channel). */
async function post() {
    const token = process.env.BLOOM_SLACK_BOT_TOKEN;
    if (!token) {
        throw new Error(
            "BLOOM_SLACK_BOT_TOKEN is not set as a secret that this repository can use, so the nightly could not be reported to Slack.",
        );
    }
    const response = await fetch("https://slack.com/api/chat.postMessage", {
        method: "POST",
        headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify(slackBody(process.env.CONTENT ?? "")),
    });
    const reply = await response.json();
    // Slack answers HTTP 200 even when it refuses a message; `ok` says which.
    if (!reply.ok) throw new Error(`Slack refused the nightly report: ${reply.error}`);
}

async function main() {
    if (process.argv[2] === "--post") return post();
    const folder = process.argv[2];
    if (!folder) throw new Error("usage: node scripts/nightly-report.mjs <results folder>");
    const outcomes = Object.fromEntries(
        ["BUILD", "KVM", "JOB", ...suites.map((s) => s.outcomeVariable)].map((v) => [v, process.env[v] ?? ""]),
    );
    const content = composeReport({
        outcomes,
        results: readResults(folder),
        timings: await readTimings(),
        branch: process.env.BRANCH ?? "master",
        runUrl: process.env.RUN_URL ?? "",
        bloomPlayer: process.env.BLOOM_PLAYER ?? "",
    });
    console.log(content);
    if (process.env.GITHUB_OUTPUT) {
        fs.appendFileSync(
            process.env.GITHUB_OUTPUT,
            `content<<REPORT_MESSAGE_EOF\n${content}\nREPORT_MESSAGE_EOF\n`,
        );
    }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    await main();
}
