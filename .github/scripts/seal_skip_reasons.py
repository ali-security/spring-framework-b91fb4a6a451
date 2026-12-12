#!/usr/bin/env python3
import os
import re
import sys
import xml.etree.ElementTree as ET

ANNOT_RE = re.compile(r"@(Ignore|Disabled\w*|Enabled\w*|IfProfileValue)\b")
ASSUME_RE = re.compile(r"\bassume\w*\s*\(|\bAssume\.|\bAssumptions\.")
SETUP_RE = re.compile(r"@(Before|BeforeClass|BeforeEach|BeforeAll)\b")
NEXT_DECL_RE = re.compile(r"^\s*(@Test\b|@ParameterizedTest\b|(public|private|protected)\s[^=;]*\(\s*[^)]*\)\s*(throws\s[\w.,\s]+)?\{?\s*$)")

_cache = {}


def read_lines(path):
    if path not in _cache:
        try:
            with open(path, encoding="utf-8", errors="replace") as fh:
                _cache[path] = fh.read().splitlines()
        except Exception:
            _cache[path] = []
    return _cache[path]


def rel(root, path):
    try:
        return os.path.relpath(path, root)
    except Exception:
        return path


def build_index(root):
    """basename (without extension) -> list of source files under any src/ dir."""
    index = {}
    for dirpath, dirnames, filenames in os.walk(root):
        depth = rel(root, dirpath).count(os.sep)
        keep = []
        for d in dirnames:
            if d in (".git", ".gradle", "node_modules"):
                continue
            if d in ("build", "out") and depth <= 1:
                continue
            keep.append(d)
        dirnames[:] = keep
        if os.sep + "src" + os.sep not in dirpath + os.sep and not dirpath.endswith(os.sep + "src"):
            continue
        for f in filenames:
            if f.endswith(".java") or f.endswith(".kt"):
                index.setdefault(f.rsplit(".", 1)[0], []).append(os.path.join(dirpath, f))
    for k in index:
        index[k].sort(key=lambda p: (os.sep + "test" + os.sep) not in p)
    return index


def method_decl_re(method):
    return re.compile(r"(\bvoid|\bfun)\s+`?" + re.escape(method) + r"`?\s*\(")


def find_method(lines, method):
    if not method:
        return None
    rx = method_decl_re(method)
    for i, line in enumerate(lines):
        s = line.strip()
        if s.startswith("//") or s.startswith("*"):
            continue
        if rx.search(line):
            return i
    return None


def annotations_above(lines, idx, limit=8):
    for j in range(idx - 1, max(-1, idx - 1 - limit), -1):
        s = lines[j].strip()
        if ANNOT_RE.search(s):
            return s
        if s.endswith(";") or s == "}" or s.endswith("{"):
            break
    return None


def comment_adjacent(lines, idx):
    for j in range(idx - 1, max(-1, idx - 4), -1):
        s = lines[j].strip()
        if s.startswith("//"):
            return s
        if s.startswith("@") or s == "":
            continue
        break
    for j in range(idx + 1, min(len(lines), idx + 3)):
        s = lines[j].strip()
        if s.startswith("//"):
            return s
    return None


def body_assume(lines, idx, limit=25):
    # Start below the declaration line: a method named assume*() must not match itself.
    for j in range(idx + 1, min(len(lines), idx + 1 + limit)):
        if NEXT_DECL_RE.search(lines[j]):
            break
        s = lines[j].strip()
        if s.startswith("import") or s.startswith("*"):
            continue
        if ASSUME_RE.search(s):
            # Include up to 2 preceding and 1 following body statements so the
            # cause of the assumption (e.g. setTestGroups("")) is visible.
            ctx = []
            for k in range(max(idx + 1, j - 2), min(len(lines), j + 2)):
                t = lines[k].strip()
                if t and not t.startswith("//") and t != "}" and not t.startswith("@"):
                    ctx.append(t)
            return " ; ".join(ctx)[:240]
    return None


def analyze_method(root, path, lines, idx):
    where = "%s:%d" % (rel(root, path), idx + 1)
    a = annotations_above(lines, idx)
    if a:
        return "%s [%s]" % (a, where)
    b = body_assume(lines, idx)
    if b:
        return "%s [%s]" % (b, where)
    c = comment_adjacent(lines, idx)
    if c:
        return "%s [%s]" % (c, where)
    return None


def setup_assume(root, path, lines):
    for i, line in enumerate(lines):
        if SETUP_RE.search(line.strip()):
            for j in range(i + 1, min(len(lines), i + 4)):
                if re.search(r"\(\s*[^)]*\)\s*(throws[^{]*)?\{?\s*$", lines[j]):
                    b = body_assume(lines, j)
                    if b:
                        return "%s (in %s setup) [%s:%d]" % (b, line.strip(), rel(root, path), j + 1)
                    break
    return None


def class_level(root, path, lines, simple):
    decl = re.compile(r"\b(class|interface)\s+" + re.escape(simple) + r"\b")
    for i, line in enumerate(lines):
        s = line.strip()
        if s.startswith("//") or s.startswith("*"):
            continue
        if decl.search(line):
            a = annotations_above(lines, i, limit=10)
            if a:
                return "class-level %s [%s:%d]" % (a, rel(root, path), i + 1)
            return None
    return None


def superclass_of(lines, simple):
    text = "\n".join(lines)
    m = re.search(r"\bclass\s+" + re.escape(simple) + r"\b[^{]*?\bextends\s+([\w.]+)", text, re.S)
    if not m:
        m = re.search(r"\bclass\s+" + re.escape(simple) + r"\b[^{]*?:\s*([\w.]+)\s*\(", text, re.S)
    return m.group(1).split(".")[-1] if m else None


def locate(root, index, module, outer):
    relpath = outer.replace(".", "/")
    for sub in ("java", "kotlin"):
        for ext in (".java", ".kt"):
            p = os.path.join(root, module, "src", "test", sub, relpath + ext)
            if os.path.isfile(p):
                return p
    base = relpath.split("/")[-1]
    for p in index.get(base, []):
        if p.replace(os.sep, "/").endswith(relpath + ".java") or p.replace(os.sep, "/").endswith(relpath + ".kt"):
            return p
    cands = index.get(base, [])
    return cands[0] if cands else None


def clean_method(name):
    m = re.split(r"[\[(]", name or "", maxsplit=1)[0].strip()
    return m if re.match(r"^[A-Za-z_$][\w$]*$", m) else ""


def derive(root, index, module, cls, method_raw):
    outer = cls.split("$")[0]
    simple = cls.split("$")[-1].split(".")[-1]
    method = clean_method(method_raw)
    path = locate(root, index, module, outer)
    chain = []
    if path:
        cur_path, cur_simple = path, simple
        seen = set()
        while cur_path and (cur_path, cur_simple) not in seen and len(chain) < 8:
            seen.add((cur_path, cur_simple))
            lines = read_lines(cur_path)
            chain.append((cur_path, lines))
            sup = superclass_of(lines, cur_simple)
            if not sup:
                break
            cands = index.get(sup, [])
            cur_path, cur_simple = (cands[0] if cands else None), sup
        r = class_level(root, path, read_lines(path), simple)
        if r:
            return r
        for p, lines in chain:
            idx = find_method(lines, method)
            if idx is not None:
                r = analyze_method(root, p, lines, idx)
                if r:
                    return r
        for p, lines in chain:
            r = setup_assume(root, p, lines)
            if r:
                return r
        # Assumption in a non-annotated hook (e.g. an onSetUp() override called
        # from the superclass @Before): report the first class-wide assume line.
        for p, lines in chain:
            for i, line in enumerate(lines):
                s = line.strip()
                if s.startswith("import") or s.startswith("*") or s.startswith("//"):
                    continue
                if ASSUME_RE.search(s):
                    return "%s (class-wide assumption) [%s:%d]" % (s, rel(root, p), i + 1)
    if method:
        rx = method_decl_re(method)
        for files in index.values():
            for p in files:
                if (os.sep + "test" + os.sep) not in p:
                    continue
                lines = read_lines(p)
                for i, line in enumerate(lines):
                    if rx.search(line):
                        r = analyze_method(root, p, lines, i)
                        if r:
                            return r + " (repo-wide match)"
                        break
    return None


def main():
    root = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")
    index = build_index(root)
    total = from_msg = from_src = not_found = files = 0
    groups = {}
    counts = {}
    print("===== SKIPPED TEST REASONS =====")
    for module in sorted(os.listdir(root)):
        results = os.path.join(root, module, "build", "test-results")
        if not os.path.isdir(results):
            continue
        for dirpath, _, filenames in os.walk(results):
            for f in sorted(filenames):
                if not f.endswith(".xml"):
                    continue
                files += 1
                try:
                    tree = ET.parse(os.path.join(dirpath, f))
                except Exception as e:
                    print("SKIP REASON parse error in %s: %s" % (os.path.join(dirpath, f), e))
                    continue
                stdout_skip = ""
                for so in tree.getroot().iter("system-out"):
                    for ln in (so.text or "").splitlines():
                        if re.search(r"skipping", ln, re.I):
                            stdout_skip = ln.strip()[:200]
                            break
                for tc in tree.getroot().iter("testcase"):
                    sk = tc.find("skipped")
                    if sk is None:
                        continue
                    total += 1
                    cls = tc.get("classname", "") or ""
                    name = tc.get("name", "") or ""
                    reason = (sk.get("message") or "").strip() or (sk.text or "").strip()
                    if reason:
                        from_msg += 1
                        reason = reason.splitlines()[0]
                    else:
                        try:
                            reason = derive(root, index, module, cls, name)
                        except Exception as e:
                            reason = None
                            print("SKIP REASON lookup error for %s#%s: %s" % (cls, name, e))
                        if reason:
                            from_src += 1
                        else:
                            not_found += 1
                            reason = "reason not found in source"
                    if stdout_skip:
                        reason = "%s | test stdout: %s" % (reason, stdout_skip)
                    key = (cls.replace("org.springframework.", "o.s."),
                           re.sub(r"\s*\[[^\]]*:\d+\]( \(repo-wide match\))?", "", reason)[:300])
                    meth = re.split(r"[\[]", name, maxsplit=1)[0].strip()
                    groups.setdefault(key, [])
                    if meth not in groups[key]:
                        groups[key].append(meth)
                    counts[key] = counts.get(key, 0) + 1
    for (c, r), meths in sorted(groups.items()):
        ml = ", ".join(meths)
        if len(ml) > 160:
            ml = ml[:157] + "..."
        print("SKIP REASON %s x%d [%s]: %s" % (c, counts[(c, r)], ml, r))
    print("SKIP REASONS TOTAL: %d skipped test cases across %d result files "
          "(%d from XML message, %d derived from source, %d not found)"
          % (total, files, from_msg, from_src, not_found))


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print("skip-reasons: unexpected error: %s" % exc)
    sys.exit(0)
