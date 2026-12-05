#!/usr/bin/env python3
"""Fast repository checks for AY+ Srot copyright and licence packaging."""
from pathlib import Path
import json
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

# The root GPL text and the copy shown by the Android app must remain identical.
assert (ROOT / "LICENSE").read_bytes() == (
    ROOT / "app/src/main/assets/licenses/GPL-3.0-or-later.txt"
).read_bytes(), "Bundled GPL text differs from root LICENSE"

apache = read("app/src/main/assets/licenses/Apache-2.0.txt")
assert "Apache License" in apache and "Version 2.0, January 2004" in apache

# Parse XML resources: this also catches an XML declaration displaced by a header.
ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
ET.parse(ROOT / "app/src/main/res/xml/network.xml")

# JSON manifests must remain valid JSON (no comment-style copyright headers).
manifest = json.loads(read("setu/srot_setu/web/manifest.webmanifest"))
assert "A² presents" in manifest.get("description", "")

# Attribution and dependency notices must remain visible and mutually consistent.
for path in ("COPYRIGHT", "ATTRIBUTION.md", "NOTICE.md", "THIRD_PARTY_NOTICES.md", "README.md"):
    content = read(path)
    assert "A² presents" in content, f"Missing project attribution in {path}"
assert "GPL-3.0-or-later" in read("ATTRIBUTION.md")
assert "NewPipeExtractor" in read("NOTICE.md")
assert "AndroidX Media3" in read("THIRD_PARTY_NOTICES.md")
assert "yt-dlp-ejs" in read("THIRD_PARTY_NOTICES.md")

# Verify APK packaging preserves upstream license and NOTICE resources.
gradle = read("app/build.gradle")
assert "merges += ['META-INF/LICENSE*', 'META-INF/NOTICE*']" in gradle
assert "excludes += ['META-INF/LICENSE*', 'META-INF/NOTICE*']" not in gradle

# Every first-party source file in these implementation trees must identify its SPDX licence.
source_roots = ("core/src/main", "dhara/src/main", "app/src/main", "setu/srot_setu")
checked = 0
for source_root in source_roots:
    for path in (ROOT / source_root).rglob("*"):
        if not path.is_file() or path.name == "manifest.webmanifest":
            continue
        suffix = path.suffix.lower()
        if suffix not in {".java", ".py", ".js", ".css", ".html", ".svg", ".xml"}:
            continue
        first_lines = "\n".join(path.read_text(encoding="utf-8").splitlines()[:3])
        assert "A² presents" in first_lines or "SPDX-License-Identifier: GPL-3.0-or-later" in first_lines, (
            f"Missing first-party copyright/SPDX header: {path.relative_to(ROOT)}"
        )
        checked += 1

print(f"Licensing checks passed ({checked} first-party source files checked).")
