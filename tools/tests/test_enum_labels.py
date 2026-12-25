"""LD-078: every value of the enumerations the screens show has a word in Arabic and in English, wherever it is shown.

The urgent case type (LD-075) was added to the enumeration and to the case screens, but not to the report exports, whose
inventory then answered 500. The backend side is held by ReportLabelsCoverageTest; this test holds the screens: a value added to
one of these enumerations without its entry in both language catalogs of the frontend fails the build."""
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
JAVA = REPO / "backend" / "src" / "main" / "java" / "com" / "lawdesk"
MESSAGES = REPO / "frontend" / "src" / "i18n" / "messages"

# enumeration file -> the key of each value in the frontend catalogs
ENUMS = [
    ("cases/CaseType.java", "cases.type.{}"),
    ("cases/CaseStatus.java", "cases.status.{}"),
    ("cases/PartyRole.java", "cases.role.{}"),
    ("cases/Side.java", "intake.position.{}"),
    ("proceedings/Stage.java", "proceedings.stage.{}"),
    ("proceedings/Outcome.java", "proceedings.outcome.{}"),
]


def values(path):
    """The constants of the enumeration in `path`, comments and constructor arguments left out."""
    text = path.read_text(encoding="utf-8")
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"//[^\n]*", "", text)
    body = text[text.index("{", re.search(r"\benum\s+\w+", text).end()) + 1:]
    depth, end = 0, len(body)
    for i, ch in enumerate(body):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif ch in ";}" and depth == 0:
            end = i
            break
    names = []
    for part in re.split(r",(?![^()]*\))", body[:end]):
        match = re.match(r"\s*([A-Z][A-Z0-9_]*)\b", part)
        if match:
            names.append(match.group(1))
    return names


def keys(language):
    found = set()
    for file in MESSAGES.glob("*.%s.ts" % language):
        found.update(re.findall(r"^\s*'([^']+)':", file.read_text(encoding="utf-8"), flags=re.M))
    return found


class EnumLabelsTest(unittest.TestCase):
    def test_the_enumerations_are_read(self):
        self.assertIn("URGENT", values(JAVA / "cases/CaseType.java"))
        self.assertIn("SUSPENDED", values(JAVA / "cases/CaseStatus.java"))
        self.assertGreaterEqual(len(values(JAVA / "proceedings/Stage.java")), 6)

    def test_every_value_has_a_word_in_both_languages(self):
        missing = []
        for language in ("ar", "en"):
            known = keys(language)
            for file, pattern in ENUMS:
                for value in values(JAVA / file):
                    if pattern.format(value) not in known:
                        missing.append("%s: %s" % (language, pattern.format(value)))
        self.assertEqual([], missing, "values without a word in the frontend catalogs")


if __name__ == "__main__":
    unittest.main()
