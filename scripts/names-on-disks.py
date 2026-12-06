#!/usr/bin/env python3
"""Writes what two disks say of names, to the tables Output's tests hold Output to.

    python3.13 scripts/names-on-disks.py      # on macOS, in a home on APFS as macOS makes it

windows-reserved-names.txt is what CPython's ntpath answers, from Microsoft's "Naming Files,
Paths, and Namespaces", for every name a binding's file or directory could be tried with: which
of them Windows keeps no file of as they are spelt. The names asked are every reserved device in
three cases with every ending the rule reads, the names beside them that are not devices, and
every ASCII character between two letters. The rule there is Windows' alone: which names Output
takes in a directory at all (`.`, `..`, the empty name, short names) is its own and held by its
own test.

one-file-on-macos.txt is what macOS's file system does with two spellings of a name: for every
code point that has another spelling by case or by composition (its capital, its small letter,
its folded case, its title case, and it decomposed or composed), whether a file made under the
one is found under the other. Output takes no two names a disk keeps as one file.

Each table's first line says what wrote it, after `#`. Each other line is `1` or `0`, a space, and
the name or the two names a space apart, with a space, a backslash and every character outside
printable ASCII written `\\uXXXX`, so that no line ends in a space an editor would take off.
"""

import ntpath
import os
import pathlib
import platform
import sys
import tempfile
import unicodedata

if sys.version_info < (3, 13):
    sys.exit("ntpath answers which names Windows reserves from Python 3.13")
if sys.platform != "darwin":
    sys.exit("which names are one file is asked of macOS's file system")

TABLES = pathlib.Path(__file__).resolve().parent.parent / "bindings/api/src/test/resources/souther/bindings"


def written(name):
    return "".join(c if 0x20 < ord(c) < 0x7f and c != "\\" else "\\u%04x" % ord(c)
                   if ord(c) <= 0xffff else "\\u%04x\\u%04x" % surrogates(c) for c in name)


def surrogates(c):
    code = ord(c) - 0x10000
    return 0xd800 + (code >> 10), 0xdc00 + (code & 0x3ff)


def table(name, header, lines):
    (TABLES / name).write_text("".join(line + "\n" for line in [header] + lines), encoding="ascii")
    print(f"{name}: {len(lines)} lines, {sum(line[0] == '1' for line in lines)} of them 1")


DEVICES = sorted(ntpath._reserved_names)
NEAR = ["COM0", "COM10", "COM⁴", "COM２", "LPT0", "LPT⁰", "CONSOLE", "CONIN",
        "CONOUT", "CONIN$$", "_CON", "_CONIN$", "XCON", "ICON", "Order", "Behavior", "Data", "x",
        "CONıN$", "ſHOP", "AUХ"]
ENDINGS = ["", " ", "  ", ".php", " .php", ".tar.gz", ". php", "x", "-", "_", ".", "..", "$"]
OTHERS = [".", "..", "...", "a.", "a..", "a ", " a", ".a", "a.b.", "_Con.php", "x.CON", "x.nul.php"]


def cases(name):
    return dict.fromkeys([name, name.lower(), name[:1] + name[1:].lower()])


def windows_names():
    for base in DEVICES + NEAR:
        for spelt in cases(base):
            for ending in ENDINGS:
                yield spelt + ending
    for code in range(0x80):
        yield "a" + chr(code) + "b"
    yield from OTHERS


table("windows-reserved-names.txt", f"# CPython {platform.python_version()} ntpath._isreservedname",
      [("1" if ntpath._isreservedname(name) else "0") + " " + written(name)
       for name in dict.fromkeys(windows_names())])


def spellings(c):
    others = {c.upper(), c.lower(), c.casefold(), c.title(), unicodedata.normalize("NFD", c),
              unicodedata.normalize("NFC", c)}
    return sorted(other for other in others if other != c)


def takes(c):
    return unicodedata.category(c)[0] != "C" and c not in "/:"


with tempfile.TemporaryDirectory() as directory:
    probe = pathlib.Path(directory, "probe")
    probe.touch()
    if not pathlib.Path(directory, "PROBE").exists():
        sys.exit("the temporary directory is on a disk that tells case apart")
    probe.unlink()
    lines = []
    for code in range(0x110000):
        c = chr(code)
        if not takes(c) or not spellings(c):
            continue
        made = os.path.join(directory, "x" + c)
        open(made, "w").close()
        for other in spellings(c):
            found = os.path.exists(os.path.join(directory, "x" + other))
            lines.append(("1" if found else "0") + " " + written(c) + " " + written(other))
        os.remove(made)
    table("one-file-on-macos.txt", f"# macOS {platform.mac_ver()[0]}, a temporary directory", lines)
