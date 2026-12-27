#!/usr/bin/env python3
"""Build the shipped books from their free sources.

Eight books, two each for technology, creativity, art and communication. Every
one of them may be copied and passed on by anybody:

* **Public domain** in the EU as well as in the US: author *and* translator died
  before 1956. A US-only public domain is not enough, because this app is built
  and used in Germany. That rule keeps out Lippmann, Bernays and Clive Bell.
* **Openly licensed by the author**, with editing allowed. A licence without
  derivatives ("ND") is not enough: the notes and figures are taken out here.

What is left out of every book is what cannot be read aloud: notes, figures,
tables, page numbers, indexes. The last chapter of each book says so and names
the source and the licence, which is what the open licences ask for.

    python3 Tools/build_books.py [id …]      # all of them, or only these

Downloads are kept in .cache/books. *Faust I* has its own script.
"""
import hashlib
import html.parser
import io
import json
import pathlib
import re
import sys
import tarfile
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "BetterReader" / "Resources"
CACHE = ROOT / ".cache" / "books"
AGENT = "BookReaderCorpusBuilder/1.0 (offline corpus build)"

SAMPLES = ("https://deb.debian.org/debian/pool/non-free/s/sisu-markup-samples/"
           "sisu-markup-samples_7.1.3.orig.tar.xz")
SAMPLES_SHA = "21553b2d94abb7deb2fdfe8750ef363c04b0f4131986ea0491ff708597c25c23"

ROMAN = re.compile(r"^[IVXL]+\.?$")


def fetch(url):
    CACHE.mkdir(parents=True, exist_ok=True)
    kept = CACHE / url.rsplit("/", 1)[1]
    if not kept.exists():
        request = urllib.request.Request(url, headers={"User-Agent": AGENT})
        with urllib.request.urlopen(request, timeout=120) as answer:
            kept.write_bytes(answer.read())
    return kept.read_bytes()


def tidy(text):
    return " ".join(text.replace("\u00ad", "").split())


def titled(text):
    """HEADINGS IN CAPITALS as a person would write them; others untouched."""
    letters = [c for c in text if c.isalpha()]
    if not letters or sum(c.isupper() for c in letters) < 0.8 * len(letters):
        return text
    small = {"a", "an", "and", "as", "by", "for", "in", "of", "on", "or", "the", "to", "with"}
    words = text.lower().split()
    return " ".join(w if i and w in small and not words[i - 1].endswith((":", "?")) else
                    re.sub(r"[a-z]", lambda m: m.group().upper(), w, count=1)
                    for i, w in enumerate(words)).replace("Hdi", "HDI")


class Shelf:
    """Collects chapters → sections → paragraphs in the shape the app reads."""

    def __init__(self):
        self.chapters = []

    def chapter(self, title):
        self.chapters.append({"part": "unknown", "number": len(self.chapters) + 1,
                              "title": title, "sections": []})
        self.section("", "")

    def section(self, title, roman=""):
        here = self.chapters[-1]["sections"]
        if here and not here[-1]["paragraphs"] and not here[-1]["title"]:
            here.pop()
        here.append({"number": len(here) + 1, "roman": roman, "title": title, "paragraphs": []})

    def paragraph(self, text, broken=False):
        text = tidy(text)
        if not any(c.isalpha() for c in text):
            return
        here = self.chapters[-1]["sections"][-1]["paragraphs"]
        # On a printed page the second one may start with a noun, hence `broken`.
        if here and (text[0].islower() and here[-1][-1] not in ".?!:;”\"»)«"
                     or broken and len(here[-1]) > 80 and here[-1][-1].isalpha()):
            here[-1] += " " + text
        else:
            here.append(text)

    def done(self):
        for chapter in self.chapters:
            chapter["sections"] = [s for s in chapter["sections"] if s["paragraphs"]]
            for number, section in enumerate(chapter["sections"], 1):
                section["number"] = number
        kept = [c for c in self.chapters if c["sections"]]
        for number, chapter in enumerate(kept, 1):
            chapter["number"] = number
        return kept


# --- Project Gutenberg -------------------------------------------------------

class Page(html.parser.HTMLParser):
    """An HTML book as a flat run of ("h", text) and ("p", text)."""

    VOID = {"br", "img", "hr", "meta", "link", "input", "col", "wbr"}
    SILENT = {"head", "style", "script", "table", "header", "footer"}
    CLASSES = {"footnote", "footnotes", "pagenum", "figcenter", "figleft", "figright",
               "fnanchor", "fnanchor1", "caption", "capt", "toc"}
    BLOCKS = {"p", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "li"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.stack, self.out, self.text, self.kind = [], [], [], None
        self.dropcap = False

    def handle_starttag(self, tag, attrs):
        if tag in self.VOID:
            if tag == "br":
                self.text.append(" ")
            return
        attrs = dict(attrs)
        classes = set((attrs.get("class") or "").split())
        silent = (tag in self.SILENT or bool(classes & self.CLASSES) or attrs.get("id") == "tnote"
                  or bool(self.stack and self.stack[-1][1]))
        if not silent and tag in self.BLOCKS:
            self.flush()
            self.kind = "h" if tag[0] == "h" else "p"
        if "letra" in classes:
            self.dropcap = True
        self.stack.append((tag, silent))

    def handle_endtag(self, tag):
        if tag not in [t for t, _ in self.stack]:
            return
        while True:
            opened, silent = self.stack.pop()
            if opened in self.BLOCKS and not silent:
                self.flush()
            if opened == tag:
                return

    def handle_data(self, data):
        if not (self.stack and self.stack[-1][1]) and self.kind:
            self.text.append(data)

    def flush(self):
        text = tidy("".join(self.text))
        if self.dropcap:            # "WHEN we look" was a W and an HEN
            text = re.sub(r"^(\W*\w)(\w+)", lambda m: m[1] + m[2].lower(), text)
        if text and self.kind:
            self.out.append((self.kind, text))
        self.text, self.kind, self.dropcap = [], None, False


def gutenberg(book):
    """`chapters` names every heading that opens one, in order, and its title.

    Named rather than guessed: a heading that is not on the list ends what was
    being read, so a table of contents or an index can never slip in, and one
    that has moved in the source stops the build instead of losing a chapter.
    """
    number = book["gutenberg"]
    page = Page()
    page.feed(fetch(f"https://www.gutenberg.org/cache/epub/{number}/pg{number}-images.html").decode("utf-8"))
    page.close()
    shelf, waiting, reading, note = Shelf(), list(book["chapters"]), False, False
    for kind, text in page.out:
        text = re.sub(r"[{(]Greek: ([^{}]*?)[})]", r"\1", text)
        text = re.sub(r"\s*(?:\[\d+\]|\{\d+\})", "", text)
        if kind == "h":
            if waiting and text.upper().startswith(waiting[0][0].upper()):
                shelf.chapter(waiting.pop(0)[1])
                reading = True
            elif reading and book.get("stratagems") and ROMAN.match(text):
                # The transcription prints the eleventh as "XL."
                roman = text.rstrip(".").replace("XL", "XI")
                shelf.section(f"Stratagem {roman}")
            elif text.rstrip(".") not in book.get("ignore", ()):
                reading = False
        elif reading:
            # A note stands in braces and may run over several paragraphs.
            note = note or text.startswith("{Footnote")
            if not note and not text.startswith(book.get("drop", "{")):
                shelf.paragraph(text, broken=True)
            note = note and not text.endswith("}")
    if waiting:
        sys.exit(f"{book['id']}: heading not found: {waiting[0][0]}")
    return shelf


# --- SiSU markup -------------------------------------------------------------

def sisu(book):
    """The openly licensed books, from the plain-text sources Debian keeps."""
    archive = fetch(SAMPLES)
    if hashlib.sha256(archive).hexdigest() != SAMPLES_SHA:
        sys.exit("the archive of book sources is not the one this was written for")
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:xz") as tar:
        name = f"sisu-markup-samples-7.1.3/data/samples/current/en/{book['sisu']}.sst"
        text = tar.extractfile(name).read().decode("utf-8")

    text = text[text.index("\n:A~"):]
    text = re.sub(r"^%.*$", "", text, flags=re.M)                       # comments
    text = re.sub(r"~\{.*?\}~", "", text, flags=re.S)                   # notes
    text = re.sub(r"\s*,\{\[pg [^\]]*\]\},", "", text)                  # page numbers
    text = re.sub(r"^=\{.*?\}[ \t]*$", "", text, flags=re.S | re.M)     # index entries
    text = re.sub(r"^table\{.*?^\}table", "", text, flags=re.S | re.M)
    text = re.sub(r"^\{table.*?(?=\n\s*\n)", "", text, flags=re.S | re.M)
    # Verse is quoted from others, whose rights the author's licence does not
    # carry: chapter 8 of Benkler opens with a song that is still protected.
    text = re.sub(r"^poem\{.*?^\}poem", "", text, flags=re.S | re.M)
    text = re.sub(r"^(?:group\{|\}group|```.*)$", "", text, flags=re.M)

    shelf, reading, part = Shelf(), False, ""
    for block in re.split(r"\n\s*\n", text):
        block = tidy(block.replace("\\\\", " ").replace("&nbsp;", " "))
        heading = re.match(r"^(:[A-D]|[1-4])~(\S*)\s*(.*)$", block)
        if heading:
            level, key, title = heading.groups()
            title = re.sub(r"[~-]#$", "", title).strip()
            if level.startswith(":"):
                part = titled(title)
            elif level == "1":
                title = book.get("titles", {}).get(key or title, title)
                if title.startswith("["):
                    title = part
                elif title == "Introduction" and part:
                    title = part
                title = re.sub(r"^Chapter (\d+) - ", r"\1. ", title)
                reading = key not in book["skip"] and title not in book["skip"]
                if reading:
                    shelf.chapter(titled(title))
            elif reading:
                shelf.section(titled(title))
            continue
        if not reading or not block or re.match(r"^\{\S+\.png|^!_ Table |^\{~|^\.\s|^[a-f]\. |^\\\*", block):
            continue
        block = re.sub(r"^(?:_\d?\*?|!_)\s+", "", block)
        block = re.sub(r"\{\s*([^{}]*?)\s*\}(?:https?|mailto):\S+", r"\1", block)       # links
        for _ in range(3):
            block = re.sub(r"[/*_!\"^+,-]\{(.*?)\}[/*_!\"^+,-]", r"\1", block)          # emphasis
        block = re.sub(r"[~-]#$", "", block)
        if "{" not in block:
            block = block.rstrip("}")               # one stray brace in the source
        shelf.paragraph(re.sub(r"\s*--\s*", "—", block))
    return shelf


# --- The books ---------------------------------------------------------------

PD = "Public domain: the author died in {}."
PD_DE = "Gemeinfrei: Der Autor starb {}."

BOOKS = [
    # Technology
    {"id": "networks", "sisu": "the_wealth_of_networks.yochai_benkler",
     "edition": "Yochai Benkler, The Wealth of Networks. Yale University Press, 2006",
     "source": "https://cyber.harvard.edu/wealth_of_networks/",
     "license": "CC BY-NC-SA 2.5, https://creativecommons.org/licenses/by-nc-sa/2.5/",
     "rights": "Copyright 2006 Yochai Benkler. Licensed under Creative Commons "
               "Attribution-NonCommercial-ShareAlike 2.5; this edited text is under the same licence.",
     "skip": {"attribution", "acknowledgments", "!blurb"}},
    {"id": "cathedral", "sisu": "the_cathedral_and_the_bazaar.eric_s_raymond",
     "edition": "Eric S. Raymond, The Cathedral and the Bazaar. Version 3.0, 2000",
     "source": "http://www.catb.org/~esr/writings/cathedral-bazaar/",
     "license": "Open Publication License 2.0",
     "rights": "Copyright 2000 Eric S. Raymond. Permission is granted to copy, distribute and/or modify "
               "this document under the terms of the Open Publication License, version 2.0.",
     "skip": set()},
    # Creativity
    {"id": "freeculture", "sisu": "free_culture.lawrence_lessig",
     "edition": "Lawrence Lessig, Free Culture. Penguin Press, 2004",
     "source": "https://lessig.org/product/free-culture/",
     "license": "CC BY-NC 1.0, https://creativecommons.org/licenses/by-nc/1.0/",
     "rights": "Copyright 2004 Lawrence Lessig. Licensed under Creative Commons "
               "Attribution-NonCommercial 1.0.",
     "titles": {"us": "Afterword: Us, Now", "them": "Afterword: Them, Soon"},
     "skip": {"attribution", "webnotes", "acknowledgements", "about", "misc", "jacket", "links"}},
    {"id": "intentions", "gutenberg": 887,
     "edition": "Oscar Wilde, Intentions. Methuen, London 1913, first published 1891",
     "license": "public domain (Wilde died 1900)", "rights": PD.format(1900),
     "chapters": [("THE DECAY OF LYING", "The Decay of Lying"),
                  ("PEN, PENCIL AND POISON", "Pen, Pencil and Poison"),
                  ("THE CRITIC AS ARTIST", "The Critic as Artist, Part One"),
                  ("THE CRITIC AS ARTIST", "The Critic as Artist, Part Two"),
                  ("THE TRUTH OF MASKS", "The Truth of Masks")]},
    # Art
    {"id": "geistige", "gutenberg": 46203, "language": "de",
     "edition": "Wassily Kandinsky, Über das Geistige in der Kunst. 3. Auflage, Piper, München 1912",
     "license": "public domain (Kandinsky died 1944)", "rights": PD_DE.format(1944),
     "ignore": {"I", "II", "III", "IV", "V", "VI", "VII", "VIII"},
     "chapters": [("VORWORT ZUR ERSTEN", "Vorwort zur ersten Auflage"),
                  ("VORWORT ZUR ZWEITEN", "Vorwort zur zweiten Auflage"),
                  ("EINLEITUNG", "I. Einleitung"), ("DIE BEWEGUNG", "II. Die Bewegung"),
                  ("GEISTIGE WENDUNG", "III. Geistige Wendung"), ("DIE PYRAMIDE", "IV. Die Pyramide"),
                  ("WIRKUNG DER FARBE", "V. Wirkung der Farbe"),
                  ("FORMEN- UND", "VI. Formen- und Farbensprache"), ("THEORIE", "VII. Theorie"),
                  ("KUNSTWERK UND", "VIII. Kunstwerk und Künstler"), ("SCHLUSSWORT", "Schlusswort")]},
    {"id": "vision", "gutenberg": 54154,
     "edition": "Roger Fry, Vision and Design. Chatto & Windus, London 1920",
     "license": "public domain (Fry died 1934)", "rights": PD.format(1934),
     "drop": "DEDICATED",
     "chapters": [(t.upper(), t) for t in (
         "Preface", "Art and Life", "An Essay in Æsthetics", "The Ottoman and the Whatnot",
         "The Artist’s Vision", "Art and Socialism", "Art and Science", "The Art of the Bushmen")]
     + [(t.upper(), t) for t in (
         "Negro Sculpture", "Ancient American Art", "The Munich Exhibition of Mohammedan Art", "Giotto",
         "The Art of Florence", "The Jacquemart-André Collection", "Dürer and His Contemporaries",
         "El Greco", "Three Pictures in Tempera by William Blake", "Claude",
         "Aubrey Beardsley’s Drawings", "The French Post-Impressionists",
         "Drawings at the Burlington Fine Arts Club", "Paul Cézanne", "Renoir",
         "A Possible Domestic Architecture", "Jean Marchand", "Retrospect")]},
    # Communication
    {"id": "controversy", "gutenberg": 10731, "stratagems": True,
     "edition": "Arthur Schopenhauer, The Art of Controversy. Translated by T. Bailey Saunders, 1896",
     "license": "public domain (Schopenhauer died 1860, Saunders 1928)",
     "rights": "Public domain: the author died in 1860, the translator in 1928.",
     "chapters": [("PRELIMINARY", "Preliminary: Logic and Dialectic"),
                  ("THE BASIS OF ALL", "The Basis of All Dialectic"), ("STRATAGEMS", "Stratagems"),
                  ("ON THE COMPARATIVE", "Interest and Beauty in Works of Art"),
                  ("PSYCHOLOGICAL", "Psychological Observations"),
                  ("ON THE WISDOM", "On the Wisdom of Life: Aphorisms"),
                  ("GENIUS AND", "Genius and Virtue")]},
    {"id": "massen", "gutenberg": 30843, "language": "de",
     "edition": "Sigmund Freud, Massenpsychologie und Ich-Analyse. "
                "Internationaler Psychoanalytischer Verlag, 1921",
     "license": "public domain (Freud died 1939)", "rights": PD_DE.format(1939),
     "chapters": [(t, t) for t in (
         "I. Einleitung", "II. Le Bon's Schilderung der Massenseele",
         "III. Andere Würdigungen des kollektiven Seelenlebens", "IV. Suggestion und Libido",
         "V. Zwei künstliche Massen: Kirche und Heer", "VI. Weitere Aufgaben und Arbeitsrichtungen",
         "VII. Die Identifizierung", "VIII. Verliebtheit und Hypnose", "IX. Der Herdentrieb",
         "X. Die Masse und die Urhorde", "XI. Eine Stufe im Ich", "XII. Nachträge")]},
]


def about(book, shelf):
    german = book.get("language") == "de"
    shelf.chapter("Zu dieser Ausgabe" if german else "About This Edition")
    shelf.paragraph(book["edition"] + ".")
    shelf.paragraph(book["rights"])
    shelf.paragraph(
        "Für diesen Reader bearbeitet im Dezember 2026: Anmerkungen, Abbildungen, Tabellen, "
        "Seitenzahlen und Register fehlen." if german else
        "Edited for this reader in December 2026: notes, figures, tables, quoted verse set apart from "
        "the text, page numbers and the index are left out." if "sisu" in book else
        "Edited for this reader in December 2026: notes, figures, tables, page numbers and the index "
        "are left out.")
    shelf.paragraph(("Quelle: " if german else "Source: ") + book["source"])


def main():
    wanted = set(sys.argv[1:])
    if wanted - {b["id"] for b in BOOKS}:
        sys.exit("unknown: " + ", ".join(sorted(wanted - {b["id"] for b in BOOKS})))
    for book in BOOKS:
        if wanted and book["id"] not in wanted:
            continue
        book.setdefault("source", f"https://www.gutenberg.org/ebooks/{book.get('gutenberg')}")
        shelf = sisu(book) if "sisu" in book else gutenberg(book)
        about(book, shelf)
        chapters = shelf.done()
        (OUT / f"{book['id']}.json").write_text(json.dumps(
            {"edition": book["edition"], "source": book["source"], "license": book["license"],
             "retrieved": "2026-12-27", "chapters": chapters}, ensure_ascii=False), encoding="utf-8")
        paragraphs = [p for c in chapters for s in c["sections"] for p in s["paragraphs"]]
        print(f"{book['id']:12} {len(chapters):3} chapters {len(paragraphs):5} paragraphs "
              f"{sum(len(p.split()) for p in paragraphs):7} words")


if __name__ == "__main__":
    main()
