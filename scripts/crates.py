"""What a .crate holds, read out of the archive itself, and what one holds that another does not.

A crate is a gzipped tar of regular files under <name>-<version>/, its Cargo.toml among them, and is
taken as the map from each file's path to whether it is executable and the SHA-256 of what it holds.
That is what Cargo puts in it: it packs each file as 0755 or 0644 by whether its owner may run it,
and nothing of when or by whom. Anything else in the archive, a link, a device, a path that is
absolute, climbs out of the crate's directory, is not under it, says a file twice or holds a control
character, is not a crate, and is refused before anything is compared. Nothing is unpacked.

usage:
  python3 -I scripts/crates.py check <crate> <root>
      refuses <crate> where it is not a crate under <root>/
  python3 -I scripts/crates.py compare <published> <now> <root>
      prints what <now> changed, added and does not have of <published>, under a heading for each,
      in that order and each by path, every file compared but .cargo_vcs_info.json, which names the
      commit packaged and not anything packaged; and nothing where they hold the same

Run with -I, so nothing in the current directory or the environment is imported in place of the
standard library: what is read is a registry's.
"""

import hashlib
import sys
import tarfile
import unicodedata

NAMED_ELSEWHERE = ".cargo_vcs_info.json"


class NotACrate(Exception):
    pass


def entries(path, root):
    """The crate at <path> as {path under root: (executable, sha256)}."""
    held = {}
    try:
        with tarfile.open(path, mode="r:gz") as archive:
            for member in archive:
                name = member.name
                if any(unicodedata.category(c) == "Cc" for c in name):
                    raise NotACrate(f"{path} holds a name with a control character: {name!r}")
                parts = name.split("/")
                if name.startswith("/") or ".." in parts:
                    raise NotACrate(f"{path} holds {name}, which is not under {root}/")
                if member.isdir():
                    if parts[0] != root:
                        raise NotACrate(f"{path} holds {name}, which is not under {root}/")
                    continue
                if not member.isreg():
                    raise NotACrate(f"{path} holds {name}, which is not a regular file")
                if len(parts) < 2 or parts[0] != root or "" in parts[1:]:
                    raise NotACrate(f"{path} holds {name}, which is not under {root}/")
                inside = "/".join(parts[1:])
                if inside in held:
                    raise NotACrate(f"{path} holds {name} twice")
                digest = hashlib.sha256()
                stream = archive.extractfile(member)
                for chunk in iter(lambda: stream.read(1 << 16), b""):
                    digest.update(chunk)
                held[inside] = (bool(member.mode & 0o100), digest.hexdigest())
    except (tarfile.TarError, OSError, EOFError) as failure:
        raise NotACrate(f"{path} is not a crate, which is a gzipped tar: {failure}")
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
            for line in differences(entries(arguments[1], root), entries(arguments[2], root)):
                print(line)
            return 0
    except NotACrate as refusal:
        print(refusal, file=sys.stderr)
        return 1
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
