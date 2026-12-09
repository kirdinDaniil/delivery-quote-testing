import io
import json
import os
import re
import shutil
import subprocess

ESCAPE = re.compile(r"\x1b\[[0-9;]*m")
TIMEOUT_SECONDS = 900


def read(path):
    with io.open(path, "rb") as handle:
        return handle.read().decode("utf-8").replace("\r\n", "\n")


def write(path, text):
    with io.open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)


def degarble_line(raw):
    raw = ESCAPE.sub("", raw)
    for codepage in ("cp866", "cp1251"):
        try:
            candidate = raw.encode(codepage, errors="strict").decode("utf-8", errors="strict")
        except (UnicodeEncodeError, UnicodeDecodeError):
            continue
        if candidate == raw or candidate.isprintable():
            return candidate
    return raw


def degarble(raw):
    return "\n".join(degarble_line(line) for line in raw.splitlines())


def failed_tests(log):
    found = []
    previous = ""
    for raw_line in log.splitlines():
        line = degarble_line(raw_line)
        text = ESCAPE.sub("", line)
        if line.startswith("==> X "):
            found.append(re.split(r"\s{2,}", line[len("==> X "):])[0].strip())
        elif "*** FAILED ***" in text or "*** ABORTED ***" in text:
            name = re.sub(r"^\[(info|error)\] - ?", "", text)
            name = re.sub(r" \*\*\* (FAILED|ABORTED) \*\*\*.*$", "", name).strip()
            if name.startswith("should ") and previous.startswith("[info] "):
                name = previous[len("[info] "):] + " " + name
            found.append(name)
        previous = text
    return found


def summary_counts(log):
    munit = re.findall(r"(Passed|Failed): Total (\d+), Failed (\d+), Errors (\d+), Passed (\d+)", log)
    scalatest = re.findall(r"Total number of tests run: (\d+)", log)
    failed = re.findall(r"Tests: succeeded (\d+), failed (\d+), canceled (\d+)", log)
    counts = {}
    if munit:
        counts["munit"] = {
            "total": int(munit[-1][1]),
            "failed": int(munit[-1][2]),
            "errors": int(munit[-1][3]),
        }
    if scalatest:
        counts["scalatest"] = {"total": int(scalatest[-1])}
        if failed:
            counts["scalatest"]["failed"] = int(failed[-1][1])
    return counts


def sbt_command():
    launcher = shutil.which("sbt")
    if launcher is None:
        raise SystemExit("sbt is not on PATH")
    return ["cmd.exe", "/c", launcher] if os.name == "nt" else [launcher]


def sbt_environment():
    environment = dict(os.environ)
    encoding = "-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
    environment["SBT_OPTS"] = (environment.get("SBT_OPTS", "") + " " + encoding).strip()
    return environment


def run(project, results_path, mutants, sbt_tasks):
    originals = {}
    for _, path, _, _, _ in mutants:
        originals.setdefault(path, read(path))
    command = sbt_command() + ["-batch"] + sbt_tasks
    log_dir = os.path.join(os.path.dirname(results_path), "logs")
    os.makedirs(log_dir, exist_ok=True)
    results = []
    try:
        for name, path, label, old, new in mutants:
            source = originals[path]
            occurrences = source.count(old)
            if occurrences != 1:
                results.append({"id": name, "label": label, "error": "pattern found %d times" % occurrences})
                print(name, "SKIPPED: pattern found %d times" % occurrences, flush=True)
                continue
            write(path, source.replace(old, new))
            try:
                completed = subprocess.run(
                    command, cwd=project, capture_output=True, timeout=TIMEOUT_SECONDS, env=sbt_environment())
                log = (completed.stdout + completed.stderr).decode("utf-8", errors="replace")
            finally:
                write(path, source)
            failed = failed_tests(log)
            counts = summary_counts(log)
            reported = [group.get(key, 0) for group in counts.values() for key in ("failed", "errors")]
            outcome = ("killed" if failed or any(reported) else "survived") if counts else "NO SUMMARY"
            with io.open(os.path.join(log_dir, name + ".log"), "w", encoding="utf-8") as handle:
                handle.write(degarble(log))
            results.append({
                "id": name,
                "label": label,
                "file": os.path.basename(path),
                "outcome": outcome,
                "counts": counts,
                "failed": failed,
            })
            print(name, outcome, "failed tests: %d" % len(failed), flush=True)
            with io.open(results_path, "w", encoding="utf-8") as handle:
                json.dump(results, handle, ensure_ascii=False, indent=1)
    finally:
        for path, text in originals.items():
            write(path, text)
    print("done, sources restored; results in %s" % os.path.relpath(results_path, project), flush=True)
    return results


def project_root():
    return os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
