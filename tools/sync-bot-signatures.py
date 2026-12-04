#!/usr/bin/env python3
"""Propose new bot user-agent signatures from a public crawler list.

Background
----------
The CMS counts a session as a bot when its User-Agent contains one of the signatures in the
``bot_list`` table. The signatures a release ships live in
``src/main/webapp/WEB-INF/bot-list/bot-signatures.csv`` and are merged into that table at
startup (``UpdateBotUserAgentListCommand``). That file only grows when somebody edits it, and
for four months nobody did: the table was seeded in August 2026 and new crawlers were counted
as human visitors until an admin happened to notice one.

This tool is the half that notices. It compares the shipped file against the
``crawler-user-agents`` project's JSON list (https://github.com/monperrus/crawler-user-agents)
and appends the crawlers that are new. ``.github/workflows/bot-signatures.yml`` runs it weekly
and opens a pull request with the result, so a person reads every addition before it ships.
The running application never fetches the list.

What it does
------------
The feed is a list of objects whose ``pattern`` is a regular expression. The CMS does a plain,
case-insensitive substring match, so only a pattern that is a literal string can be used as it
is. For every feed pattern not already recorded in ``tools/bot-signatures-seen.txt``:

  * ``added``   -- the pattern is a literal (after removing escapes such as ``\\/``) of five or
    more characters from a conservative character set, and no shipped signature already
    matches it. It is appended to the CSV with a label taken from the feed.
  * ``covered`` -- a shipped signature is already a substring of it (``Googlebot-Image`` when
    ``Googlebot`` ships), so it would add nothing.
  * ``manual``  -- it is a real regular expression, is shorter than five characters, or
    contains a character outside the allowed set. It is listed for a person to translate by
    hand, and is not added.

Every pattern it looked at is then recorded in the seen file, whatever the outcome. That file
is what makes a decision stick: a reviewer who deletes a proposed row from the CSV will not be
offered it again next week, and neither will a ``manual`` pattern nobody wanted.

The feed is third-party text that ends up in a committed file and a pull request body, so
nothing from it is written verbatim: signatures and labels are restricted to a small character
set, and the report quotes other patterns as JSON strings inside a code block.

Modes
-----
Default is REPORT-ONLY: it prints what it would do and changes nothing. Pass ``--write`` to
update the CSV and the seen file.

Usage:
  python3 tools/sync-bot-signatures.py <root> --feed crawler-user-agents.json [--write]

Exit codes: 0 = ran (whether or not anything was new), 2 = bad usage or an unusable feed.
A feed with fewer than 100 entries is treated as unusable: the real one has well over a
thousand, and a truncated download must not be mistaken for "nothing new" and recorded.
"""

import csv
import io
import json
import os
import re
import sys

SIGNATURES = os.path.join('src', 'main', 'webapp', 'WEB-INF', 'bot-list', 'bot-signatures.csv')
SEEN = os.path.join('tools', 'bot-signatures-seen.txt')
HEADER = ['Partial User Agent', 'Label']

# The same floor SaveBotUserAgentCommand enforces on the admin form.
MIN_LENGTH = 5
MAX_LENGTH = 255
MAX_LABEL_LENGTH = 100
MIN_FEED_ENTRIES = 100

# What a signature may contain. Deliberately narrower than what a User-Agent may contain: no
# quote, comma, backtick, angle bracket or @, so a row cannot break the CSV or the pull request
# body it is reported in, and cannot mention anyone.
SIGNATURE_CHARS = re.compile(r'^[A-Za-z0-9 ._/:;+()\-]+$')
LABEL_STRIP = re.compile(r'[^A-Za-z0-9 ._/:()\-]')

# Characters that mean something in a regular expression when not escaped.
REGEX_META = set('[](){}|^$*+?.')


def to_literal(pattern):
    """The plain string a regex pattern matches, or None when it is not a literal.

    An escaped punctuation character (``\\/``, ``\\.``, ``\\-``) is that character. An escaped
    letter or digit (``\\d``, ``\\b``) is a regex class, and any unescaped metacharacter is a
    regex operator; either makes the pattern something a substring match cannot express.
    """
    out = []
    i = 0
    while i < len(pattern):
        c = pattern[i]
        if c == '\\':
            if i + 1 >= len(pattern):
                return None
            nxt = pattern[i + 1]
            if nxt.isalnum():
                return None
            out.append(nxt)
            i += 2
            continue
        if c in REGEX_META:
            return None
        out.append(c)
        i += 1
    return ''.join(out)


def make_label(entry):
    """A short label from the feed's description or URL, restricted to safe characters."""
    text = entry.get('description') or entry.get('url') or ''
    if not isinstance(text, str):
        text = ''
    text = text.split('. ')[0]
    text = LABEL_STRIP.sub(' ', text)
    text = ' '.join(text.split())
    if len(text) > MAX_LABEL_LENGTH:
        text = text[:MAX_LABEL_LENGTH - 3].rstrip() + '...'
    return text


def read_signatures(path):
    with open(path, newline='', encoding='utf-8') as fh:
        rows = list(csv.reader(fh))
    if not rows or rows[0] != HEADER:
        raise ValueError(f'{path} must start with the header {",".join(HEADER)}')
    return [row[0].strip() for row in rows[1:] if row and row[0].strip()]


def read_seen(path):
    if not os.path.exists(path):
        return set()
    with open(path, encoding='utf-8') as fh:
        return {line.rstrip('\n') for line in fh if line.strip() and not line.startswith('#')}


def classify(feed, shipped, seen):
    """Sort the unseen feed patterns into (added rows, covered patterns, manual patterns)."""
    shipped_lower = [s.lower() for s in shipped]
    added, covered, manual, reviewed = [], [], [], []
    for entry in feed:
        pattern = entry.get('pattern') if isinstance(entry, dict) else None
        if not isinstance(pattern, str) or not pattern or '\n' in pattern or '\r' in pattern:
            continue
        if pattern in seen or pattern in reviewed:
            continue
        reviewed.append(pattern)
        literal = to_literal(pattern)
        if literal is not None:
            literal = literal.strip()
        if (literal is None or not MIN_LENGTH <= len(literal) <= MAX_LENGTH
                or not SIGNATURE_CHARS.match(literal)):
            manual.append(pattern)
            continue
        lower = literal.lower()
        if any(s in lower for s in shipped_lower):
            covered.append(pattern)
            continue
        added.append((literal, make_label(entry)))
        shipped_lower.append(lower)
    return added, covered, manual, reviewed


def report(added, covered, manual):
    lines = []
    lines.append(f'Bot signature sync: {len(added)} added, {len(covered)} already covered, '
                 f'{len(manual)} need a person.')
    if added:
        lines.append('')
        lines.append('Added to `bot-signatures.csv`. Delete any row you do not want; it will not be '
                     'proposed again.')
        lines.append('')
        lines.append('```')
        for literal, label in added:
            lines.append(f'{literal}  ({label})' if label else literal)
        lines.append('```')
    if manual:
        lines.append('')
        lines.append('Not added, because the pattern is a regular expression, is too short, or has '
                     'characters the tool does not accept. Add a plain substring by hand if the '
                     'crawler matters:')
        lines.append('')
        lines.append('```')
        for pattern in manual:
            lines.append(json.dumps(pattern).replace('`', "'"))
        lines.append('```')
    return '\n'.join(lines)


def write_changes(sig_path, seen_path, added, reviewed):
    if added:
        with open(sig_path, 'rb') as fh:
            ends_with_newline = fh.read().endswith(b'\n')
        buffer = io.StringIO()
        writer = csv.writer(buffer, lineterminator='\n')
        for row in added:
            writer.writerow(row)
        with open(sig_path, 'a', encoding='utf-8', newline='') as fh:
            if not ends_with_newline:
                fh.write('\n')
            fh.write(buffer.getvalue())
    if reviewed:
        existed = os.path.exists(seen_path)
        with open(seen_path, 'a', encoding='utf-8', newline='') as fh:
            if not existed:
                fh.write('# Feed patterns sync-bot-signatures.py has already looked at. One per line, exactly\n'
                         '# as the feed spells them. Delete a line to have that pattern considered again.\n')
            for pattern in reviewed:
                fh.write(pattern + '\n')


def main(argv):
    args = [a for a in argv[1:] if not a.startswith('--')]
    write = '--write' in argv
    feed_path = None
    if '--feed' in argv:
        index = argv.index('--feed')
        if index + 1 < len(argv):
            feed_path = argv[index + 1]
            args = [a for a in args if a != feed_path]
    if feed_path is None or len(args) > 1:
        print(__doc__.strip().split('Usage:')[1].split('Exit codes:')[0].strip(), file=sys.stderr)
        return 2
    root = args[0] if args else '.'

    try:
        with open(feed_path, encoding='utf-8') as fh:
            feed = json.load(fh)
    except (OSError, ValueError) as e:
        print(f'error: the feed could not be read: {e}', file=sys.stderr)
        return 2
    if not isinstance(feed, list) or len(feed) < MIN_FEED_ENTRIES:
        print(f'error: the feed is not a list of at least {MIN_FEED_ENTRIES} entries; '
              'refusing to treat a truncated download as "nothing new"', file=sys.stderr)
        return 2

    sig_path = os.path.join(root, SIGNATURES)
    seen_path = os.path.join(root, SEEN)
    try:
        shipped = read_signatures(sig_path)
    except (OSError, ValueError) as e:
        print(f'error: {e}', file=sys.stderr)
        return 2
    seen = read_seen(seen_path)

    added, covered, manual, reviewed = classify(feed, shipped, seen)
    print(report(added, covered, manual))
    if write:
        write_changes(sig_path, seen_path, added, reviewed)
    elif reviewed:
        print('\n(report only; pass --write to update the files)')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
