#!/usr/bin/env python3
"""Génère app/src/main/res/values{,-fr}/strings.xml depuis strings.py (table anglais/français).

Usage : python3 tools/i18n/generate.py   (depuis z6remote/)
Contrôles : mêmes paramètres dans les deux langues, pas de « % » orphelin, pas de mot réservé Java.
"""
import pathlib, re, sys

here = pathlib.Path(__file__).resolve().parent
ns = {}
exec((here / "strings.py").read_text(encoding="utf-8"), ns)
S = ns["S"]
P = ns.get("P", {})
LABELLED = ns.get("LABELLED", set())
JAVA_KEYWORDS = set("abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null".split())

def args(v):
    return sorted(re.findall(r"%(\d)\$([sd])", v))

def esc(v):
    v = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    v = v.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')
    if v.startswith(("@", "?")):
        v = "\\" + v
    # Android supprime les espaces de début et de fin hors guillemets
    return '"%s"' % v if v != v.strip() else v

errors = []
# Clé répétée : en Python la seconde écrase la première sans bruit (une chaîne disparaîtrait de l'interface)
import ast
seen = {}
for node in ast.walk(ast.parse((here / "strings.py").read_text(encoding="utf-8"))):
    target = None
    if isinstance(node, ast.Assign) and isinstance(node.value, ast.Dict) and isinstance(node.targets[0], ast.Name):
        target, d = node.targets[0].id, node.value
    elif isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) and node.func.attr == "update" \
            and isinstance(node.func.value, ast.Name) and node.args and isinstance(node.args[0], ast.Dict):
        target, d = node.func.value.id, node.args[0]
    if target:
        for k in d.keys:
            if isinstance(k, ast.Constant):
                if (target, k.value) in seen:
                    errors.append(f"{k.value} : clé définie deux fois (lignes {seen[(target, k.value)]} et {k.lineno})")
                seen[(target, k.value)] = k.lineno
for k, (en, fr) in S.items():
    if k in JAVA_KEYWORDS:
        errors.append(f"{k} : mot réservé Java")
    if args(en) != args(fr):
        errors.append(f"{k} : paramètres différents ({en!r} / {fr!r})")
    for v in (en, fr):
        rest = re.sub(r"%\d\$[sd]|%%", "", v)
        if "%" in rest or (not args(v) and "%%" in v):
            errors.append(f"{k} : « % » mal formé dans {v!r}")
for k, (en, fr) in P.items():
    if k in S:
        errors.append(f"{k} : à la fois chaîne et pluriel")
    for forms in (en, fr):
        if set(forms) != {"one", "other"}:
            errors.append(f"{k} : formes one/other attendues")
    ref = args(en["other"])
    for v in list(en.values()) + list(fr.values()):
        if args(v) != ref:
            errors.append(f"{k} : paramètres différents dans {v!r}")
if errors:
    sys.exit("\n".join(errors))

root = here.parent.parent / "app/src/main/res"
for folder, idx, label in (("values", 0, "Anglais (langue par défaut)"), ("values-fr", 1, "Français")):
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             f"<!-- {label} : généré par tools/i18n/generate.py, ne pas modifier à la main. -->",
             '<resources xmlns:tools="http://schemas.android.com/tools">']
    lines += [f'    <string name="{k}"' + (' tools:ignore="PluralsCandidate"' if k in LABELLED else "") + f'>{esc(v[idx])}</string>' for k, v in S.items()]
    for k, v in P.items():
        lines.append(f'    <plurals name="{k}">')
        # Le français distingue aussi « many » (grands nombres ronds) : même forme que « other » ici
        quantities = ("one", "many", "other") if folder == "values-fr" else ("one", "other")
        lines += [f'        <item quantity="{q}">{esc(v[idx].get(q, v[idx]["other"]))}</item>' for q in quantities]
        lines.append("    </plurals>")
    lines.append("</resources>")
    (root / folder / "strings.xml").write_text("\n".join(lines) + "\n", encoding="utf-8")
print(f"{len(S)} chaînes et {len(P)} pluriels × 2 langues")
