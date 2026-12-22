// Runs one of Bloom Reader's test suites for the nightly run (.github/workflows/nightly.yml), and
// runs the tests that failed once more, so that the report can tell a test that failed from one
// that passed only on a retry.
//
//   node scripts/nightly-suite.mjs unit <results folder>
//   node scripts/nightly-suite.mjs instrumented <results folder>
//
// Each try's Gradle results folder (its JUnit files, and for the instrumented tests each device's
// logcat) is copied whole into <results folder>/<suite>/try-1 and, when tests failed,
// <results folder>/<suite>/try-2, so a retry keeps the first try's logs. The script exits with the code of its last try, so the
// workflow's step fails when a test failed on both tries. A first try that failed without a
// failing test in its results (the code did not compile, the emulator went away) is not tried
// again, and neither is one in which the app's process crashed: the instrumentation then stops,
// and the tests after the crash are in no results file, so a pass on a retry of the crashed test
// would hide them.
//
// The instrumented tests run on the one device that adb sees, or on $ANDROID_SERIAL.
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseJUnit } from "./nightly-report.mjs";

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

/** Each suite's Gradle task, the folder where Gradle writes its JUnit files, and the arguments
 * that make Gradle run only the given tests ("class#method"). */
export const suites = {
    unit: {
        task: "testAlphaDebugUnitTest",
        resultsFolder: "app/build/test-results/testAlphaDebugUnitTest",
        only: (tests) => tests.flatMap((t) => ["--tests", t.replace("#", ".")]),
    },
    instrumented: {
        task: "connectedAlphaDebugAndroidTest",
        resultsFolder: "app/build/outputs/androidTest-results/connected",
        only: (tests) => [
            `-Pandroid.testInstrumentationRunnerArguments.class=${tests.join(",")}`,
        ],
    },
};

/** The JUnit files under a folder, at any depth (Gradle puts the instrumented results in a folder
 * per flavor and device). */
function junitFiles(folder) {
    if (!fs.existsSync(folder)) return [];
    return fs
        .readdirSync(folder, { recursive: true })
        .map((name) => path.join(folder, name))
        .filter((file) => file.endsWith(".xml") && fs.statSync(file).isFile());
}

/** The failed tests in a try's JUnit files, as "class#method", each once. */
export function failedTests(xmlTexts) {
    const failed = new Set();
    for (const xml of xmlTexts) {
        for (const test of parseJUnit(xml)) {
            if (test.status === "failed") failed.add(`${test.classname}#${test.name}`);
        }
    }
    return [...failed];
}

/** Whether a try's JUnit files show that the instrumentation stopped before the end of the run
 * (AGP: "Test failed to run to completion. Reason: 'Instrumentation run failed due to 'Process
 * crashed.''"). Older AGP versions word it "Instrumentation run failed due to 'Process crashed.'"
 * without the first sentence, so each phrase is matched on its own. */
export function runStoppedEarly(xmlTexts) {
    return xmlTexts.some((xml) => /failed to run to completion|Instrumentation run failed|Process crashed/.test(xml));
}

function runTry(suite, extraArgs, destination) {
    const { task, resultsFolder } = suites[suite];
    // Gradle leaves the last run's files there, so a try reads only its own.
    fs.rmSync(path.join(repoRoot, resultsFolder), { recursive: true, force: true });
    const gradlew = path.join(repoRoot, process.platform === "win32" ? "gradlew.bat" : "gradlew");
    // On Windows the command goes through cmd.exe, which needs a path with spaces quoted.
    const command = process.platform === "win32" ? `"${gradlew}"` : gradlew;
    const args = [task, "--continue", ...extraArgs];
    console.log(`> ${gradlew} ${args.join(" ")}`);
    const result = spawnSync(command, args, {
        cwd: repoRoot,
        stdio: "inherit",
        shell: process.platform === "win32",
    });
    fs.mkdirSync(destination, { recursive: true });
    const source = path.join(repoRoot, resultsFolder);
    if (fs.existsSync(source)) fs.cpSync(source, destination, { recursive: true });
    const files = junitFiles(source);
    return {
        code: result.status ?? 1,
        xml: files.map((file) => fs.readFileSync(file, "utf8")),
    };
}

function main() {
    const [suite, resultsFolder] = process.argv.slice(2);
    if (!suites[suite] || !resultsFolder) {
        throw new Error(
            `usage: node scripts/nightly-suite.mjs ${Object.keys(suites).join("|")} <results folder>`,
        );
    }
    const folder = path.resolve(resultsFolder, suite);
    fs.rmSync(folder, { recursive: true, force: true });
    const first = runTry(suite, [], path.join(folder, "try-1"));
    if (first.code === 0) return 0;
    if (runStoppedEarly(first.xml)) {
        console.log("The first try stopped before the end of the run, so it is not tried again.");
        return first.code;
    }
    const failed = failedTests(first.xml);
    if (failed.length === 0) {
        console.log("The first try failed with no failing test in its results, so it is not tried again.");
        return first.code;
    }
    console.log(`Trying the ${failed.length} failed test(s) again: ${failed.join(", ")}`);
    const second = runTry(suite, suites[suite].only(failed), path.join(folder, "try-2"));
    return second.code;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    process.exitCode = main();
}
