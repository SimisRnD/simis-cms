"""Tests for tools/image-cve-report.py, which decides whether the daily scan found anything."""
import importlib.util
import json
from pathlib import Path

TOOL = Path(__file__).resolve().parent.parent / "image-cve-report.py"
_spec = importlib.util.spec_from_file_location("image_cve_report", TOOL)
tool = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(tool)


def write(path, *vulns, name="ghcr.io/simisrnd/simis-cms-db:latest", cls="os-pkgs"):
    path.write_text(json.dumps({"ArtifactName": name, "Results": [{
        "Class": cls,
        "Vulnerabilities": [
            {"VulnerabilityID": c, "PkgName": p, "Severity": "HIGH"} for c, p in vulns],
    }]}))
    return str(path)


def run(tmp_path, *reports):
    out = tmp_path / "out"
    out.write_text("")
    code = tool.main([*reports, "--github-output", str(out)])
    return code, dict(line.split("=") for line in out.read_text().splitlines())


def test_a_clean_scan_counts_zero(tmp_path):
    code, out = run(tmp_path, write(tmp_path / "a.json"))
    assert (code, out["count"]) == (0, "0")


def test_findings_from_every_report_are_counted_once(tmp_path):
    db = write(tmp_path / "db.json", ("CVE-1", "libc6"), ("CVE-1", "libc6"), ("CVE-1", "locales"))
    app = write(tmp_path / "app.json", ("CVE-1", "libc6"), name="ghcr.io/simisrnd/simis-cms:latest")
    code, out = run(tmp_path, db, app)
    assert (code, out["count"]) == (0, "3")


def test_the_fingerprint_follows_the_findings_and_not_their_order_or_the_tag(tmp_path):
    a = run(tmp_path, write(tmp_path / "a.json", ("CVE-1", "x"), ("CVE-2", "y")))[1]
    b = run(tmp_path, write(tmp_path / "b.json", ("CVE-2", "y"), ("CVE-1", "x"),
                            name="ghcr.io/simisrnd/simis-cms-db@sha256:abc"))[1]
    c = run(tmp_path, write(tmp_path / "c.json", ("CVE-3", "x"), ("CVE-2", "y")))[1]
    assert a["fingerprint"] == b["fingerprint"] != c["fingerprint"]


def test_a_scan_that_read_no_packages_is_an_error_not_a_clean_result(tmp_path):
    empty = tmp_path / "empty.json"
    empty.write_text(json.dumps({"ArtifactName": "x"}))
    truncated = tmp_path / "truncated.json"
    truncated.write_text('{"Results": [')
    good = write(tmp_path / "good.json")
    for bad in (str(empty), str(truncated), str(tmp_path / "missing.json"),
                write(tmp_path / "lang.json", cls="lang-pkgs")):
        assert run(tmp_path, good, bad) == (2, {})
