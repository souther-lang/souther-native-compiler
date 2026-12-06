#!/usr/bin/env python3
"""Writes what CPython's ntpath says Windows keeps no file of, for each name a binding's file or
directory could be tried with, to the table Output's tests hold Output.takesAsAName to.

CPython (3.13 and later) states the rule from Microsoft's "Naming Files, Paths, and Namespaces"
independently of this repository: a name ending in a dot or a space, a name holding a character
Windows reserves, and a device's name before the first dot, trailing spaces taken off, in any
case. The names asked are every reserved device in three cases with every ending the rule reads,
the names beside them that are not devices, and every ASCII character between two letters.

    python3.13 scripts/windows-reserved-names.py

The table's first line says which CPython wrote it, after `#`. Each other line is `1` or `0`, a
space, and the name, with a space, a backslash and every character outside printable ASCII
written `\\uXXXX`, so that no line ends in a space an editor would take off.

The rule here is Windows' alone: which names Output takes in a directory at all (`.`, `..`, the
empty name, short names) is its own and held by its own test.
"""

import ntpath
import pathlib
import sys

if sys.version_info < (3, 13):
    sys.exit("ntpath answers which names Windows reserves from Python 3.13")

TABLE = pathlib.Path(__file__).resolve().parent.parent / (
    "bindings/api/src/test/resources/souther/bindings/windows-reserved-names.txt")

DEVICES = sorted(ntpath._reserved_names)
NEAR = ["COM0", "COM10", "COM⁴", "COM２", "LPT0", "LPT⁰", "CONSOLE", "CONIN",
        "CONOUT", "CONIN$$", "_CON", "_CONIN$", "XCON", "ICON", "Order", "Behavior", "Data", "x",
        "CONıN$", "ſHOP", "AUХ"]
ENDINGS = ["", " ", "  ", ".php", " .php", ".tar.gz", ". php", "x", "-", "_", ".", "..", "$"]
OTHERS = [".", "..", "...", "a.", "a..", "a ", " a", ".a", "a.b.", "_Con.php", "x.CON", "x.nul.php"]


def cases(name):
    return dict.fromkeys([name, name.lower(), name[:1] + name[1:].lower()])


def names():
    for base in DEVICES + NEAR:
        for spelt in cases(base):
            for ending in ENDINGS:
                yield spelt + ending
    for code in range(0x80):
        yield "a" + chr(code) + "b"
    yield from OTHERS


def written(name):
    return "".join(c if 0x20 < ord(c) < 0x7f and c != "\\" else "\\u%04x" % ord(c) for c in name)


lines = [("1" if ntpath._isreservedname(name) else "0") + " " + written(name)
         for name in dict.fromkeys(names())]
lines.insert(0, f"# CPython {sys.version.split()[0]} ntpath._isreservedname")
TABLE.parent.mkdir(parents=True, exist_ok=True)
TABLE.write_text("".join(line + "\n" for line in lines), encoding="ascii")
print(f"{len(lines) - 1} names,{sum(line[0] == '1' for line in lines)} reserved, written to {TABLE}")
