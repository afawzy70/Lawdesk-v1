#!/usr/bin/env python3
import os, re, sys
account, _, server = os.environ.get("LAWDESK_SSH_TARGET", "").rpartition("@")
url = os.environ.get("LAWDESK_URL", "")
# first, while a path is still whole: the file name stays, the directories go (URL paths after a host are kept)
rules = [(r"(?<![\w.>-])/(?:srv|home|root|opt|etc|var|usr|mnt|data|tmp)(?:/[\w.+@-]+)*/([\w.+@-]+)/?", r"<path>/\1")]
for value, label in ((os.environ.get("LAWDESK_SSH_TARGET", ""), "<account>@<server>"), (url, "<staging-url>"),
                     (url.split("://")[-1], "<staging-host>"), (server, "<server>")):
    if value:
        rules.append((re.escape(value), label))
if account:
    rules.append((r"\b%s\b" % re.escape(account), "<account>"))
ipv4 = r"(?:\d{1,3}\.){3}\d{1,3}"
rules += [
    # host names that carry the address (name.1-2-3-4.sslip.io and the dotted form)
    (r"\b(?:[\w-]+\.)*\d{1,3}(?:-\d{1,3}){3}(?:\.[A-Za-z][\w-]*)+", "<staging-host>"),
    (r"\b(?:[\w-]+\.)*%s(?:\.[A-Za-z][\w-]*)+" % ipv4, "<staging-host>"),
    (r"[A-Za-z_][\w.-]*@(?=%s)" % ipv4, "<account>@"),
    (r"(?<![\w.])%s(?![\d_]|\.\d)" % ipv4, "<ip>"),
    (r"(?<![\w:])(?:[0-9A-Fa-f]{1,4}:){4,7}[0-9A-Fa-f]{1,4}(?![\w:])", "<ip>"),
    (r"(?<![\w:])(?:[0-9A-Fa-f]{1,4}:){1,6}:(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4}){0,5})?(?![\w:])", "<ip>"),
    (r"\bvmi\d+\b", "<server>"),
]
rules = [(re.compile(pattern), label) for pattern, label in rules]
for raw in sys.stdin.buffer:
    line = raw.decode("utf-8", "replace")
    for pattern, label in rules:
        line = pattern.sub(label, line)
    sys.stdout.write(line)
    sys.stdout.flush()
