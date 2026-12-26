#!/usr/bin/env python3
"""The crash reporting add-on uses classes from the app it is loaded into (Kotlin, OkHttp, Timber...).
R8 renames or removes what the app itself doesn't need, and the add-on would crash on first use.

  plugin_links.py check BUNDLE APK    every class and member the add-on uses exists in the APK
  plugin_links.py rules BUNDLE        prints manager/proguard-plugin-host.pro
"""
import re
import struct
import sys
import zipfile

SYSTEM = ("Landroid/", "Ljava/", "Ljavax/", "Lorg/json/", "Lorg/w3c/", "Lorg/xml/", "Ldalvik/")
# Optional parts of Sentry that aren't bundled: it looks for them by name first, or the add-on
# leaves the feature off (tombstones, WebView tracing, the feedback form).
OPTIONAL = ("Lio/sentry/", "Lcom/abovevacant/", "Landroidx/webkit/", "Landroidx/activity/")
PRIMITIVE = {"V": "void", "Z": "boolean", "B": "byte", "S": "short", "C": "char", "I": "int", "J": "long", "F": "float", "D": "double"}


class Dex:
    def __init__(self, data):
        self.b = data
        u = self.u
        str_n, str_o, typ_n, typ_o, self.pro_n, self.pro_o, fld_n, fld_o, met_n, met_o, cls_n, cls_o = (u(0x38 + 4 * i) for i in range(12))
        self.str_o = str_o
        self.types = [self.string(u(typ_o + 4 * i)) for i in range(typ_n)]
        t = self.types
        self.fields = [(t[self.h(o)], self.string(u(o + 4)), t[self.h(o + 2)]) for o in range(fld_o, fld_o + 8 * fld_n, 8)]
        self.methods = [(t[self.h(o)], self.string(u(o + 4)), self.proto(self.h(o + 2))) for o in range(met_o, met_o + 8 * met_n, 8)]
        self.classes = {}
        for o in range(cls_o, cls_o + 32 * cls_n, 32):
            sup, ifs, body = u(o + 8), u(o + 12), u(o + 24)
            parents = [t[sup]] if sup != 0xFFFFFFFF else []
            if ifs:
                parents += [t[self.h(ifs + 4 + 2 * j)] for j in range(u(ifs))]
            self.classes[t[u(o)]] = (parents, self.members(body) if body else set())

    def u(self, o):
        return struct.unpack_from("<I", self.b, o)[0]

    def h(self, o):
        return struct.unpack_from("<H", self.b, o)[0]

    def leb(self, o):
        r = s = 0
        while True:
            x = self.b[o]
            o += 1
            r |= (x & 0x7F) << s
            s += 7
            if x < 0x80:
                return r, o

    def string(self, i):
        _, o = self.leb(self.u(self.str_o + 4 * i))
        return self.b[o : self.b.index(0, o)].decode("utf-8", "replace")

    def proto(self, i):
        o = self.pro_o + 12 * i
        p = self.u(o + 8)
        args = "".join(self.types[self.h(p + 4 + 2 * j)] for j in range(self.u(p))) if p else ""
        return f"({args}){self.types[self.u(o + 4)]}"

    def members(self, o):
        counts = []
        for _ in range(4):
            n, o = self.leb(o)
            counts.append(n)
        out = set()
        for kind, n in enumerate(counts):
            idx = 0
            for _ in range(n):
                d, o = self.leb(o)
                idx += d
                _, o = self.leb(o)
                if kind > 1:
                    _, o = self.leb(o)
                out.add((self.methods if kind > 1 else self.fields)[idx][1:])
        return out


def load(path):
    with zipfile.ZipFile(path) as z:
        return [Dex(z.read(n)) for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)]


def uses(dexes):
    own = {c for d in dexes for c in d.classes}
    out = {}

    def host(t):
        return t.startswith("L") and t not in own and not t.startswith(SYSTEM + OPTIONAL)

    for d in dexes:
        for t in filter(host, d.types):
            out.setdefault(t, set())
        for ref in d.methods + d.fields:
            if host(ref[0]):
                out[ref[0]].add(ref[1:])
    parents = {p for d in dexes for ps, _ in d.classes.values() for p in ps}
    return out, parents


def check(bundle, apk):
    classes = {}
    for d in load(apk):
        classes.update(d.classes)

    def has(cls, member):
        if cls not in classes:
            return cls.startswith(SYSTEM)
        parents, members = classes[cls]
        return member in members or any(has(p, member) for p in parents)

    missing = []
    for cls, members in sorted(uses(load(bundle))[0].items()):
        if cls not in classes:
            missing.append(cls)
        else:
            missing += [f"{cls} {n}{t}" for n, t in sorted(members) if not has(cls, (n, t))]
    print("\n".join(missing) if missing else "The add-on finds everything it uses in the app.")
    return 1 if missing else 0


def java(t):
    dims = len(t) - len(t.lstrip("["))
    t = t[dims:]
    return (t[1:-1].replace("/", ".") if t[0] == "L" else PRIMITIVE[t]) + "[]" * dims


def member(name, sig):
    if sig[0] != "(":
        return f"    {java(sig)} {name};"
    args, ret = sig[1:].split(")")
    args = ", ".join(java(a) for a in re.findall(r"\[*(?:L[^;]+;|[ZBSCIJFD])", args))
    return f"    {'' if name == '<init>' else java(ret) + ' '}{name}({args});"


def rules(bundle):
    used, parents = uses(load(bundle))
    print("# What the crash reporting add-on uses from this app. Generated, don't edit:")
    print("#   python3 scripts/ci/plugin_links.py rules <shizuku-sentry.spp> > manager/proguard-plugin-host.pro")
    for cls, members in sorted(used.items()):
        name = java(cls)
        # Extended or implemented by the add-on: the app calls back through any member.
        if cls in parents:
            print(f"-keep class {name} {{ *; }}")
            continue
        body = " {\n" + "\n".join(member(*m) for m in sorted(members)) + "\n}" if members else ""
        print(f"-keep class {name}{body}")
        # kotlin.collections.CollectionsKt and friends inherit theirs from CollectionsKt__...
        if name.endswith("Kt") and members:
            print(f"-keepclassmembers class {name}__**{body}")


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "check":
        sys.exit(check(sys.argv[2], sys.argv[3]))
    if len(sys.argv) == 3 and sys.argv[1] == "rules":
        sys.exit(rules(sys.argv[2]))
    sys.exit(__doc__)
