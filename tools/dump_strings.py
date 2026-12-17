# -*- coding: utf-8 -*-
"""Dump the three doc strings of both strings.xml files (for safe anchor editing)."""
import io
import re
import sys

ROOT = r"C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res"
KEYS = ["changelog_text", "tutorial_text", "principle_text"]


def load(path):
    with io.open(path, encoding="utf-8") as f:
        return f.read()


for rel in ["values/strings.xml", "values-zh/strings.xml"]:
    p = ROOT + "\\" + rel.replace("/", "\\")
    s = load(p)
    for k in KEYS:
        m = re.search(r'<string name="%s">(.*?)</string>' % k, s, re.S)
        print("===== %s :: %s :: %s" % (rel, k, "MISSING" if not m else str(len(m.group(1))) + " chars"))
        if m:
            sys.stdout.write(m.group(1) + "\n")
