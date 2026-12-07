"""sync-bot-signatures.py: proposing new bot signatures from a public crawler list.

The tool writes third-party text into a file the CMS ships, so the tests pin what it will
and will not take from the feed, and that a decision recorded in the seen file sticks.
"""

import json

from conftest import run_tool, write

TOOL = "sync-bot-signatures.py"
CSV = "src/main/webapp/WEB-INF/bot-list/bot-signatures.csv"
SEEN = "tools/bot-signatures-seen.txt"


def setup(repo, patterns, shipped=("Googlebot",), seen=None):
    """A repo with a shipped CSV, an optional seen file, and a feed padded to a usable size."""
    write(repo, CSV, "Partial User Agent,Label\n" + "".join(f"{s},label\n" for s in shipped))
    filler = [{"pattern": f"FillerCrawler{i}"} for i in range(100)]
    all_seen = [f["pattern"] for f in filler] + list(seen or [])
    write(repo, SEEN, "# header\n" + "".join(p + "\n" for p in all_seen))
    feed = filler + [p if isinstance(p, dict) else {"pattern": p} for p in patterns]
    return str(write(repo, "feed.json", json.dumps(feed)))


def rows(repo):
    return (repo / CSV).read_text().splitlines()[1:]


def test_a_new_literal_pattern_is_added_with_a_label(repo):
    feed = setup(repo, [{"pattern": "Amazonbot", "description": "Amazon's crawler. More text."}])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert r.returncode == 0, r.stdout + r.stderr
    assert "Amazonbot,Amazon s crawler" in rows(repo)
    assert "1 added" in r.stdout
    assert "Amazonbot" in (repo / SEEN).read_text().splitlines()


def test_report_only_changes_nothing(repo):
    feed = setup(repo, ["Amazonbot"])
    before_csv, before_seen = (repo / CSV).read_text(), (repo / SEEN).read_text()
    r = run_tool(TOOL, repo, "--feed", feed)
    assert r.returncode == 0
    assert "1 added" in r.stdout
    assert (repo / CSV).read_text() == before_csv
    assert (repo / SEEN).read_text() == before_seen


def test_an_escaped_slash_becomes_a_plain_one(repo):
    feed = setup(repo, ["BLEXBot\\/"])
    run_tool(TOOL, repo, "--feed", feed, "--write")
    assert any(row.startswith("BLEXBot/,") for row in rows(repo))


def test_a_pattern_a_shipped_signature_already_matches_is_not_added(repo):
    # "Googlebot" ships, and matching ignores case, so "googlebot-image" adds nothing
    feed = setup(repo, ["googlebot-image"])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert "0 added, 1 already covered" in r.stdout
    assert rows(repo) == ["Googlebot,label"]
    assert "googlebot-image" in (repo / SEEN).read_text().splitlines()


def test_a_regular_expression_is_listed_for_a_person_and_not_added(repo):
    feed = setup(repo, ["Bark[rR]owler", "^RiverBot", "bot\\d+", "AdsBot-Google([^-]|$)"])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert "0 added" in r.stdout and "4 need a person" in r.stdout
    assert rows(repo) == ["Googlebot,label"]
    # Recorded all the same, so the same four are not listed again next week
    seen = (repo / SEEN).read_text().splitlines()
    assert "Bark[rR]owler" in seen and "^RiverBot" in seen


def test_a_pattern_shorter_than_the_admin_form_allows_is_not_added(repo):
    feed = setup(repo, ["curl"])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert "1 need a person" in r.stdout
    assert rows(repo) == ["Googlebot,label"]


def test_feed_text_cannot_break_out_of_the_csv_or_the_report(repo):
    feed = setup(repo, [
        'Evil"Bot,injected',
        "Evil`Bot",
        "Evil@someone",
        "<script>Bot",
        {"pattern": "QuietBot", "description": 'x",=cmd()\n@team `code` <b>'},
    ])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert r.returncode == 0
    added = rows(repo)[1:]
    assert len(added) == 1 and added[0].startswith("QuietBot,")
    for forbidden in ('"', "`", "@", "<", "="):
        assert forbidden not in added[0]
    assert "`code`" not in r.stdout and "@team" not in r.stdout
    assert "Evil`Bot" not in r.stdout


def test_a_seen_pattern_is_never_proposed_again(repo):
    # A reviewer deleted the row from the CSV; the seen file is what keeps it deleted
    feed = setup(repo, ["Amazonbot"], seen=["Amazonbot"])
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert "0 added, 0 already covered, 0 need a person" in r.stdout
    assert rows(repo) == ["Googlebot,label"]


def test_running_twice_adds_once(repo):
    feed = setup(repo, ["Amazonbot"])
    run_tool(TOOL, repo, "--feed", feed, "--write")
    r = run_tool(TOOL, repo, "--feed", feed, "--write")
    assert "0 added" in r.stdout
    assert sum(1 for row in rows(repo) if row.startswith("Amazonbot,")) == 1


def test_a_truncated_feed_is_refused_and_nothing_is_recorded(repo):
    setup(repo, [])
    short = str(write(repo, "short.json", json.dumps([{"pattern": "Amazonbot"}])))
    before = (repo / SEEN).read_text()
    r = run_tool(TOOL, repo, "--feed", short, "--write")
    assert r.returncode == 2
    assert "truncated" in r.stderr
    assert (repo / SEEN).read_text() == before


def test_a_feed_that_is_not_json_is_refused(repo):
    setup(repo, [])
    bad = str(write(repo, "bad.json", "<html>rate limited</html>"))
    r = run_tool(TOOL, repo, "--feed", bad, "--write")
    assert r.returncode == 2


def test_missing_feed_argument_is_bad_usage(repo):
    setup(repo, [])
    r = run_tool(TOOL, repo, "--write")
    assert r.returncode == 2
