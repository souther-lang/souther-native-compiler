"""What a .crate holds, read out of the archive itself, and what one holds that another does not.

A crate is a gzipped tar of regular files under <name>-<version>/, its Cargo.toml among them, and is
taken as the map from each file's path to whether it is executable and the SHA-256 of what it holds.
That is what Cargo puts in it: it packs each file as 0755 or 0644 by whether its owner may run it,
and nothing of when or by whom. What a crate may hold is said of what it is, not of what it is not:
each member is a regular file, or a directory that a file is under; its name, read as UTF-8, is the
root, then one or more parts, none empty, none "." or "..", none with a control character, joined
by "/" (a directory's with one more "/" at the end, if tar wrote one); no file is named twice, and no
file is named where another is under it. Anything else is not a crate, and is refused before
anything is compared. Nothing is unpacked.

usage:
  python3 -I -B scripts/crates.py check <crate> <root>
      refuses <crate> where it is not a crate under <root>/
  python3 -I -B scripts/crates.py compare <published> <now> <root>
      prints what <now> changed, added and does not have of <published>, under a heading for each,
      in that order and each by path, every file compared but .cargo_vcs_info.json, which names the
      commit packaged and not anything packaged; and nothing where they hold the same

Run with -I, so nothing in the current directory or the environment is imported in place of the
standard library, what is read being a registry's; and with -B, so nothing is written beside this
file, whose directory is the clone's. Names are read and written as UTF-8 whatever the locale.
"""

import hashlib
import sys
import tarfile
import unicodedata

NAMED_ELSEWHERE = ".cargo_vcs_info.json"


class NotACrate(Exception):
    pass


def parts_of(path, name, root):
    """The parts of <name> under <root>, or NotACrate where it is not a crate's name."""
    parts = name.split("/")
    if (
        len(parts) < 2
        or parts[0] != root
        or any(part in ("", ".", "..") for part in parts[1:])
        or any(unicodedata.category(c) == "Cc" for c in name)
    ):
        raise NotACrate(f"{path} holds {name!r}, which is not a name under {root}/")
    return parts[1:]


def entries(path, root):
    """The crate at <path> as {path under root: (executable, sha256)}."""
    held = {}
    directories = set()
    try:
        with tarfile.open(path, mode="r:gz", encoding="utf-8", errors="strict") as archive:
            for member in archive:
                if member.isdir():
                    name = member.name[:-1] if member.name.endswith("/") else member.name
                    if name != root:
                        directories.add("/".join(parts_of(path, name, root)))
                    continue
                if not member.isreg():
                    raise NotACrate(f"{path} holds {member.name!r}, which is not a regular file")
                inside = "/".join(parts_of(path, member.name, root))
                if inside in held:
                    raise NotACrate(f"{path} holds {member.name!r} twice")
                digest = hashlib.sha256()
                stream = archive.extractfile(member)
                for chunk in iter(lambda: stream.read(1 << 16), b""):
                    digest.update(chunk)
                held[inside] = (bool(member.mode & 0o100), digest.hexdigest())
    except (tarfile.TarError, OSError, EOFError, UnicodeError) as failure:
        raise NotACrate(f"{path} is not a crate, which is a gzipped tar of UTF-8 names: {failure}")
    under = {"/".join(p.split("/")[:n]) for p in held for n in range(1, p.count("/") + 1)}
    for clash in sorted(held.keys() & under):
        raise NotACrate(f"{path} holds {root}/{clash} as a file and as a directory of files")
    for stray in sorted(directories - under):
        raise NotACrate(f"{path} holds {root}/{stray}/, which no file is under")
    if "Cargo.toml" not in held:
        raise NotACrate(f"{path} holds no {root}/Cargo.toml, as a crate does")
    return held


def differences(published, now):
    published = {p: e for p, e in published.items() if p != NAMED_ELSEWHERE}
    now = {p: e for p, e in now.items() if p != NAMED_ELSEWHERE}
    changed = []
    for path in sorted(published.keys() & now.keys()):
        (was_run, was), (is_run, is_) = published[path], now[path]
        if was != is_:
            changed.append(path)
        elif was_run != is_run:
            changed.append(f"{path} ({'executable' if is_run else 'no longer executable'})")
    lines = []
    for heading, paths in (
        ("Changed:", changed),
        ("Added:", sorted(now.keys() - published.keys())),
        ("Removed:", sorted(published.keys() - now.keys())),
    ):
        if paths:
            lines.append(heading)
            lines.extend(f"  {path}" for path in paths)
    return lines


def main(arguments):
    try:
        if len(arguments) == 3 and arguments[0] == "check":
            entries(arguments[1], arguments[2])
            return 0
        if len(arguments) == 4 and arguments[0] == "compare":
            root = arguments[3]
            said = differences(entries(arguments[1], root), entries(arguments[2], root))
            sys.stdout.buffer.write("".join(f"{line}\n" for line in said).encode("utf-8"))
            return 0
    except NotACrate as refusal:
        sys.stderr.buffer.write(f"{refusal}\n".encode("utf-8", "backslashreplace"))
        return 1
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
