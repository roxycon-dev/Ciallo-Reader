"""Read-only PROJECT_GUIDE source/name coverage; run from any directory with Python 3.9+."""
import argparse
from collections import defaultdict
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
MODULES = ("app", "backdrop", "liquidglass-core", "liquidglass-compose")
FILE_TOKEN = re.compile(r"\x60([\w.-]+\.(?:kt|java))\x60")


def sources():
    for module in MODULES:
        base = ROOT / module / "src"
        if not base.is_dir():
            raise SystemExit(f"No module sources at {base}")
        for path in sorted(base.rglob("*")):
            if ".mimosa" in path.parts or path.suffix not in {".kt", ".java"} or not path.is_file():
                continue
            yield path.relative_to(ROOT)


def check(guide, paths, check_lines):
    section = guide[guide.index("### 4.1 "):guide.index("## 5. 关键算法清单汇总")]
    names = set(FILE_TOKEN.findall(section))
    by_name = defaultdict(list)
    for path in paths:
        by_name[path.name].append(path)
    # Preserve the guide's existing filename-level convention (including historical chapters).
    missing = sorted(p.as_posix() for p in paths if p.name not in guide)
    removed = names - by_name.keys()
    noted = {name for line in section.splitlines() if "已删除" in line
             for name in FILE_TOKEN.findall(line) if name in removed}
    stale = sorted(removed - noted)
    mismatches = []
    if check_lines:
        # Modern rows explicitly include a source set/package, so same names do not collide.
        latest = {}
        for row in section.splitlines():
            columns = [part.strip(" \x60") for part in row.strip("|").split("|")]
            if len(columns) < 3 or not columns[2].isdigit() or not columns[0].startswith("app/src/"):
                continue
            latest[Path(columns[0]) / columns[1]] = int(columns[2])
        for path, listed in latest.items():
            if path in paths:
                actual = len((ROOT / path).read_text(encoding="utf-8").splitlines())
                if abs(actual - listed) > listed * .20:
                    mismatches.append(f"{path.as_posix()}: {listed} -> {actual}")
        print(f"package rows checked: {len(latest)}")
    print(f"sources: {len(paths)}; distinct filenames: {len(by_name)}; documented removals: {len(noted)}")
    for title, items in (("missing", missing), ("stale", stale), ("line drift >20%", mismatches)):
        print(f"{title}: {len(items)}")
        for item in items:
            print("  " + item)
    return bool(missing or stale or mismatches)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check-lines", action="store_true", help="also check path-qualified package tables")
    options = parser.parse_args()
    raise SystemExit(int(check((ROOT / "PROJECT_GUIDE.md").read_text(encoding="utf-8"),
                               set(sources()), options.check_lines)))
