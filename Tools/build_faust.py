#!/usr/bin/env python3
"""Build the Faust corpus from the German Wikisource proofread pages.

Goethe died in 1832, so the work is in the public domain everywhere. The source
is the **1808 first edition** as Wikisource transcribes it, page by page, from
the Cotta printing — which means its spelling is the spelling of 1808: `sey`,
`freylich`, `Bey`, `Studirzimmer`, `Thor`. That is faithful to the book and a
problem for a speaking voice, which is noted in the README rather than silently
modernised here.

Faust is verse, and this reader's model is prose: a paragraph of sentences. A
speech becomes a paragraph and its verse lines are joined, so the reading is
right and the lineation is lost. Fixing that properly means giving the model a
notion of a line, which is a larger change than fetching a text.

    python3 Tools/build_faust.py [out.json]

Needs the page dump produced by the fetch step; see README.
"""
import json
import pathlib
import re
import sys
import urllib.parse

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "BetterReader/Resources/faust.json"
API = "https://de.wikisource.org/w/api.php"
PREFIX = "Seite:Faust I (Goethe) "

SCENE = re.compile(r"\{\{LineCenterSize\|[^|]*\|[^|]*\|(.+?)\}\}", re.S)
SPEAKER = re.compile(r"^'''([^']+?)'''\s*$")


def strip_markup(text):
    """Everything that is printing, not speech."""
    text = re.sub(r"<noinclude>.*?</noinclude>", "", text, flags=re.S)
    text = re.sub(r"<ref[^>]*>.*?</ref>", "", text, flags=re.S)       # footnotes
    text = re.sub(r"\{\{Zeile\|[^}]*\}\}", "", text)                   # line numbers
    text = re.sub(r"\{\{[Ii]dt2?(?:\|[^}]*)?\}\}", "", text)           # indents, with or without a width
    text = re.sub(r"\{\{[Ll]eereSeite\}\}", "", text)
    text = re.sub(r"\{\{WsRed\|[^}]*\}\}", "", text)                   # editors' notes
    text = re.sub(r"\{\{(?:anker|Anker|GBS|Linie)[^}]*\}\}", "", text)
    text = re.sub(r"\{\{[Cc]enter\|(.*?)\}\}", r"\1", text, flags=re.S)
    # Tags carry attributes: <poem compact> is still a poem.
    text = re.sub(r"</?(?:poem|tt|small|big|br)(?:\s[^>]*)?/?>", "", text)
    text = re.sub(r"\[\[[^\]|]*\|([^\]]*)\]\]", r"\1", text)
    text = re.sub(r"\[\[([^\]]*)\]\]", r"\1", text)
    text = text.replace("'''", "").replace("''", "")
    # Anything still in braces is a template nobody taught this script
    # about. A template is never speech, so it goes — and a text that
    # grows a new one cannot quietly start reading it aloud.
    text = re.sub(r"\{\{[^{}]*\}\}", "", text)
    return text


def page_order(title):
    """`001.jpg` before `p 010.jpg`: plates and front matter sort last."""
    tail = title[len(PREFIX):].removesuffix(".jpg")
    plate = tail.startswith("p ")
    digits = re.sub(r"\D", "", tail) or "0"
    return (plate, int(digits))


def build(pages):
    body = []
    for title in sorted(pages, key=page_order):
        raw = pages[title]
        for match in SCENE.finditer(raw):
            name = strip_markup(match.group(1)).strip(" .\n")
            if name:
                body.append(("scene", name))
        body.append(("text", strip_markup(SCENE.sub("", raw))))

    chapters, current, speech = [], None, []

    def flush():
        if speech:
            line = " ".join(" ".join(speech).split())
            if line and current is not None:
                current["sections"][0]["paragraphs"].append(line)
        speech.clear()

    for kind, value in body:
        if kind == "scene":
            flush()
            current = {"part": "unknown", "number": len(chapters) + 1,
                       "title": value,
                       "sections": [{"number": 1, "roman": "", "title": "",
                                     "paragraphs": []}]}
            chapters.append(current)
            continue
        for line in value.split("\n"):
            line = line.strip()
            if not line:
                flush()
            elif SPEAKER.match(line) or (line.endswith(".") and len(line) < 40
                                         and line[:1].isupper() and " " not in line.strip(".")):
                flush()                       # a speaker's name opens a speech
                speech.append(line)
            else:
                speech.append(line)
    flush()

    # The title page produces no scene, so anything before the first one is
    # dropped rather than carried as a nameless chapter.
    return [c for c in chapters if c["sections"][0]["paragraphs"]]


def main():
    dump = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "pages.json")
    if not dump.exists():
        sys.exit(f"{dump} not found — fetch the Wikisource pages first.")
    chapters = build(json.loads(dump.read_text(encoding="utf-8")))
    out = {
        "edition": "Faust. Eine Tragödie. Erster Teil — Cotta, Tübingen 1808",
        "source": "https://de.wikisource.org/wiki/Faust_-_Der_Tragödie_erster_Teil",
        "license": "public domain (Goethe died 1832)",
        "retrieved": "2026-11-30",
        "chapters": chapters,
    }
    OUT.write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
    words = sum(len(p.split()) for c in chapters for s in c["sections"] for p in s["paragraphs"])
    print(f"scenes:     {len(chapters)}")
    print(f"paragraphs: {sum(len(s['paragraphs']) for c in chapters for s in c['sections'])}")
    print(f"words:      {words}")
    print(f"written:    {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
