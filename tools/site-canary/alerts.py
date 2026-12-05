"""Turn consecutive failed Raven canaries into opt-in feedback tickets."""

import argparse
import json
import os
from pathlib import Path
import re
import sys
import tempfile
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


STAGES = {"home", "search", "detail"}
EXPECTED_SITE_COUNT = 34
OUTCOMES = {"passed", "failed", "skipped"}
INCONCLUSIVE_SKIP_REASONS = {"request-budget-exhausted", "challenge-verification-required"}
SITE_ID = re.compile(r"[a-z0-9]{1,32}")
EXCEPTION = re.compile(r"[A-Za-z][A-Za-z0-9]{0,39}")


def read_report(path):
    rows = json.loads(path.read_text(encoding="utf-8"))["sites"]
    if not isinstance(rows, list) or len(rows) != EXPECTED_SITE_COUNT:
        raise ValueError(f"Expected one result for each of the {EXPECTED_SITE_COUNT} live sites")
    sites = {}
    for row in rows:
        site = row["siteId"]
        if not isinstance(site, str) or not SITE_ID.fullmatch(site) or site in sites:
            raise ValueError("Invalid or duplicate site ID")
        probes = row["probes"]
        if not isinstance(probes, list) or len(probes) != len(STAGES) or {p["stage"] for p in probes} != STAGES:
            raise ValueError("Expected home, search and detail results")
        failures = []
        attempted = False
        inconclusive = False
        for probe in probes:
            outcome = probe["outcome"]
            if outcome not in OUTCOMES:
                raise ValueError("Invalid stage outcome")
            attempted |= outcome != "skipped"
            inconclusive |= outcome == "skipped" and probe.get("reason") in INCONCLUSIVE_SKIP_REASONS
            if outcome == "failed":
                kind = probe.get("siteException") or "Unknown"
                if not EXCEPTION.fullmatch(kind):
                    raise ValueError("Invalid exception name")
                statuses = sorted({
                    status for hop in probe.get("http", [])
                    if type(status := hop.get("status")) is int and 100 <= status <= 599
                })
                failures.append((probe["stage"], kind, statuses))
        sites[site] = failures if failures or (attempted and not inconclusive) else None
    return sites


def read_state(path):
    if not path.exists():
        return {"lastRun": 0, "sites": {}}
    state = json.loads(path.read_text(encoding="utf-8"))
    if type(state["lastRun"]) is not int or state["lastRun"] < 0 or not isinstance(state["sites"], dict):
        raise ValueError("Invalid canary alert state")
    for row in state["sites"].values():
        if type(row["streak"]) is not int or row["streak"] < 1 or type(row["alerted"]) is not bool:
            raise ValueError("Invalid canary site state")
    return state


def save_state(path, state):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, mode="w", encoding="utf-8", delete=False) as stream:
        candidate = Path(stream.name)
        try:
            json.dump(state, stream, sort_keys=True)
            stream.write("\n")
            stream.close()
            os.replace(candidate, path)
        finally:
            candidate.unlink(missing_ok=True)


class RejectRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def feedback_submitter(endpoint):
    url = urlsplit(endpoint)
    if (url.scheme != "https" or not url.hostname or url.username is not None or
            url.path != "/api/feedback" or url.query or url.fragment):
        raise ValueError("Expected an HTTPS feedback endpoint ending in /api/feedback")
    opener = build_opener(RejectRedirects())

    def submit(site, streak, failures):
        summary = "\n".join(
            f"{stage}: {kind}. HTTP {', '.join(map(str, statuses)) or 'unavailable'}."
            for stage, kind, statuses in failures
        )
        payload = {
            "source": "app",
            "category": "bug",
            "title": f"Site canary failure: {site}",
            "body": f"The public canary has failed {streak} consecutive runs for {site}.\n{summary}",
        }
        request = Request(endpoint, data=json.dumps(payload).encode("utf-8"), method="POST",
                          headers={"Content-Type": "application/json", "User-Agent": "RavenSiteCanary/1"})
        with opener.open(request, timeout=15) as response:
            if response.status != 201 or json.loads(response.read(4096)).get("ok") is not True:
                raise OSError("Feedback did not accept the ticket")

    return submit


def run(report, path, run_id, threshold, submit=None):
    state = read_state(path)
    if run_id < state["lastRun"]:
        return True
    sites = state["sites"]
    if run_id > state["lastRun"]:
        for site, failures in report.items():
            if failures:
                row = sites.setdefault(site, {"streak": 0, "alerted": False})
                row["streak"] += 1
            elif failures is not None:
                sites.pop(site, None)
        state["lastRun"] = run_id
        save_state(path, state)

    delivered = True
    for site, failures in report.items():
        row = sites.get(site)
        if not failures or row is None or row["alerted"] or row["streak"] < threshold:
            continue
        if submit is None:
            print(f"Site canary: {site} reached {row['streak']} failed runs. Feedback endpoint is unset.")
            continue
        try:
            submit(site, row["streak"], failures)
        except (OSError, ValueError, AttributeError):
            # Do not log response contents or the operator-provided endpoint.
            print(f"Failed to create feedback ticket for {site}", file=sys.stderr)
            delivered = False
            continue
        row["alerted"] = True
        save_state(path, state)
        print(f"Created feedback ticket for {site}")
    return delivered


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--state", type=Path, required=True)
    parser.add_argument("--run-id", type=int, required=True)
    args = parser.parse_args()
    try:
        threshold = int(os.environ.get("CANARY_FAILURE_THRESHOLD") or "2")
        if threshold < 2 or args.run_id < 1:
            raise ValueError("Expected a positive run ID and a failure threshold of at least two")
        report = read_report(args.report)
        endpoint = os.environ.get("CANARY_FEEDBACK_URL")
        submit = feedback_submitter(endpoint) if endpoint else None
        return 0 if run(report, args.state, args.run_id, threshold, submit) else 1
    except (KeyError, TypeError, OSError, ValueError):
        print("Canary alert processing failed. Check the report, retained state and feedback endpoint configuration.", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
