#!/usr/bin/env python3
"""Import the resources and selected associations from an installed Atom Material Icons plugin."""

import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
from pathlib import Path, PurePosixPath
import shlex
import shutil
import sys
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile


IDE_CONFIG = Path.home() / "Library/Application Support/JetBrains/IdeaIC2026.2"
DEFAULT_PLUGIN_DIR = IDE_CONFIG / "plugins/Atom Material Icons/lib"
DEFAULT_USER_SETTINGS = IDE_CONFIG / "options/atom-icon-associations.xml"
DEFAULT_OUT = Path(__file__).resolve().parents[1] / "resources/lightjet/atom"
SCRIPT_PATH = "idea/customization/base/tools/import_atom_icons.py"
ICON_TREES = ("files", "folders", "foldersOpen")
UI_TREES = ("icons", "glyphs", "files")
RASTER_EXTENSIONS = {".png", ".gif"}
DEFAULT_PRIORITY = 100
MAX_BYTES = 40_000_000

MIT_FALLBACK = '''Copyright (c) 2015-2026 Elior "Mallowigi" Boukhobza

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
'''


def resource_path(value):
    parts = value.split("/")
    if any(part in {"", ".", ".."} for part in parts) or "\\" in value:
        raise ValueError(f"Invalid resource path: {value!r}")
    return PurePosixPath(value)


def validate_output(out, plugin_dir, settings):
    if out.is_symlink() or (out.exists() and not out.is_dir()):
        raise ValueError(f"Output must be a directory: {out}")
    out = out.resolve()
    # macOS can resolve different spellings to the same directory on disk.
    output_key = Path(str(out).casefold())
    library = Path(str((Path.home() / "Library").resolve()).casefold())
    repo = Path(str(Path(__file__).resolve().parents[4]).casefold())
    plugin = Path(str(plugin_dir.resolve()).casefold())
    settings_file = Path(str(settings.resolve()).casefold())
    if out != DEFAULT_OUT and repo in output_key.parents:
        raise ValueError(f"Output inside the checkout must be {DEFAULT_OUT}")
    for protected in (library, plugin, settings_file, repo):
        if output_key == protected or output_key in protected.parents:
            raise ValueError(f"Output would overwrite {protected}")
    if library in output_key.parents or plugin in output_key.parents:
        raise ValueError(f"Output overlaps the read-only input directories: {out}")
    return out


def collect_assets(association_jar, common_jar, patchers_xml):
    assets = {}
    raster_paths = []
    targets = {
        resource_path(patcher.attrib["append"].strip("/"))
        for group in ET.fromstring(patchers_xml)
        for patcher in group
    }
    specifications = (
        (association_jar, "assets/icons/", "", ICON_TREES),
        (common_jar, "", "ui/", UI_TREES),
    )
    counts = Counter()
    for jar, source_prefix, output_prefix, trees in specifications:
        seen = set()
        for entry in jar.infolist():
            if entry.is_dir() or not entry.filename.startswith(source_prefix):
                continue
            relative = entry.filename[len(source_prefix):]
            tree = relative.partition("/")[0]
            if tree not in trees:
                continue
            path = resource_path(relative)
            suffix = path.suffix.lower()
            if suffix == ".svg":
                counts[output_prefix + tree] += 1
            elif (jar is common_jar and suffix in RASTER_EXTENSIONS
                  and (path in targets or (
                      targets.intersection(path.parents)
                      and path.with_suffix(".svg").as_posix() not in jar.NameToInfo
                  ))):
                # Atom's path patcher tries a PNG fallback when its SVG lookup fails.
                raster_paths.append(relative)
            else:
                continue
            output_path = output_prefix + relative
            folded = output_path.casefold()
            if folded in seen:
                raise ValueError(f"Duplicate resource path: {output_path}")
            seen.add(folded)
            assets[output_path] = jar.read(entry)
        for tree in trees:
            if not counts[output_prefix + tree]:
                raise ValueError(f"No SVGs found under {source_prefix}{tree}/ in {jar.filename}")
    return assets, counts, sorted(raster_paths)


def read_overrides(component, category):
    overrides = {}
    if component is None:
        return overrides
    group = component.find(f"option[@name='selected{category.title()}Associations']")
    if group is None:
        return overrides
    for entry in group.iter():
        kind = {"RegexAssociation": "regex", "TypeAssociation": "type"}.get(entry.tag)
        if kind is None:
            continue
        fields = {option.attrib["name"]: option.attrib["value"] for option in entry.findall("option")
                  if "value" in option.attrib}
        name = fields["name"]
        if name in overrides:
            raise ValueError(f"Duplicate {category} selection: {name}")
        # The serialized list stores overrides. Association.enabled defaults to true.
        enabled = fields.pop("enabled", "true")
        if enabled not in {"true", "false"}:
            raise ValueError(f"Invalid enabled value for {category} rule {name}: {enabled!r}")
        overrides[name] = (enabled == "true", kind, fields)
    return overrides


def read_rules(association_jar, category, overrides):
    filename = "icon_associations.xml" if category == "file" else "folder_associations.xml"
    container = ET.fromstring(association_jar.read("iconGenerator/" + filename)).find("associations")
    if container is None or not len(container):
        raise ValueError(f"No rules found in {filename}")
    effective = []
    default_enabled = 0
    bundled_names = set()
    for entry in container:
        fields = entry.attrib
        name = fields["name"]
        bundled_names.add(name)
        # Atom compares defaultState to the literal string "false".
        enabled = fields.get("defaultState") != "false"
        default_enabled += enabled
        if name in overrides:
            enabled, kind, override = overrides[name]
            if kind == entry.tag:
                fields = {**fields, **override}
        if enabled:
            effective.append((entry.tag, fields))
    for name, (enabled, kind, fields) in overrides.items():
        if enabled and name not in bundled_names:
            effective.append((kind, fields))
    user_enabled = sum(enabled for enabled, _, _ in overrides.values())
    return effective, (default_enabled, user_enabled, len(overrides) - user_enabled)


def render_tsv(category, rules, assets):
    tree = "files" if category == "file" else "folders"
    columns = ["name", "kind", "pattern", "priority", "icon"]
    if category == "folder":
        columns.append("openIcon")
    paths_by_case = {path.casefold(): path for path in assets}
    rows = []
    for kind, fields in rules:
        name = fields["name"]
        if kind not in {"regex", "type"}:
            raise ValueError(f"Unexpected rule kind {kind!r} for {name}")
        pattern_key = "pattern" if kind == "regex" else "type"
        pattern = fields.get(pattern_key) or fields.get("matcher")
        if pattern is None:
            raise ValueError(f"Missing {pattern_key} for {category} rule {name}")
        priority = int(fields.get("priority", DEFAULT_PRIORITY))
        relative = fields["icon"].lstrip("/")
        for prefix in (f"assets/icons/{tree}/", f"icons/{tree}/", f"{tree}/"):
            if relative.startswith(prefix):
                relative = relative[len(prefix):]
                break
        icon = f"{tree}/{resource_path(relative)}"
        if PurePosixPath(icon).suffix.lower() != ".svg":
            raise ValueError(f"Expected an SVG for {category} rule {name}: {icon}")
        if icon not in assets:
            corrected = paths_by_case.get(icon.casefold())
            if corrected is None:
                raise ValueError(f"Missing icon for {category} rule {name}: {icon}")
            print(f"Missing exact icon path for {category} rule {name}: {icon} (using {corrected})")
            icon = corrected
        values = [name, kind, pattern, str(priority), icon]
        if category == "folder":
            open_icon = "foldersOpen/" + icon.split("/", 1)[1]
            values.append(open_icon if open_icon in assets else "")
        if any(any(separator in value for separator in "\t\r\n") for value in values):
            raise ValueError(f"TSV separator in {category} rule {name!r}")
        rows.append((priority, "\t".join(values)))
    rows.sort(key=lambda row: -row[0])
    return ("\n".join(["\t".join(columns)] + [row for _, row in rows]) + "\n").encode("utf-8")


def read_license(jars, descriptor, version):
    for jar in jars:
        for member in sorted(jar.namelist()):
            path = PurePosixPath(member)
            if str(path.parent) in {".", "META-INF"} and path.name.upper() in {
                "LICENSE", "LICENSE.TXT", "LICENSE.MIT", "LICENSE-MIT", "LICENSE.MD",
            }:
                return jar.read(member)
    header = f"Icons and rules from Atom Material Icons {version} (https://github.com/mallowigi/iconGenerator), MIT License.\n"
    # The installed plugin also ships its MIT notice in a leading descriptor comment.
    comment = descriptor.decode("utf-8-sig").split("-->", 1)[0].strip()
    if comment.startswith("<!--") and "The MIT License (MIT)" in comment and 'THE SOFTWARE IS PROVIDED "AS IS"' in comment:
        lines = [line.removeprefix("  ~").lstrip() for line in comment.splitlines()[1:]]
        return (header + "\n" + "\n".join(lines).strip() + "\n").encode("utf-8")
    return (header + "\n" + MIT_FALLBACK).encode("utf-8")


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plugin-dir", type=Path, default=DEFAULT_PLUGIN_DIR)
    parser.add_argument("--user-settings", type=Path, default=DEFAULT_USER_SETTINGS,
                        help="Atom settings XML (uses bundled defaults if the file is absent)")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    args = parser.parse_args()

    out = validate_output(args.out, args.plugin_dir, args.user_settings)
    matching_jars = list(args.plugin_dir.glob("a-file-icon-idea-*.jar"))
    if len(matching_jars) != 1:
        raise ValueError(f"Expected one a-file-icon-idea-*.jar in {args.plugin_dir}, found {len(matching_jars)}")
    association_path = matching_jars[0]
    common_path = args.plugin_dir / "common.jar"
    component = None
    if args.user_settings.exists():
        component = ET.parse(args.user_settings).find("component[@name='Atom Icon Selections Config']")
        if component is None:
            raise ValueError(f"No Atom Icon Selections Config component in {args.user_settings}")

    with ZipFile(association_path) as association_jar, ZipFile(common_path) as common_jar:
        descriptor = association_jar.read("META-INF/plugin.xml")
        version = ET.fromstring(descriptor).findtext("version")
        if not version:
            raise ValueError("Missing Atom Material Icons plugin version")
        patchers_xml = common_jar.read("icon_patchers.xml")
        assets, svg_counts, raster_paths = collect_assets(association_jar, common_jar, patchers_xml)
        assets["icon_patchers.xml"] = patchers_xml
        assets["LICENSE"] = read_license((association_jar, common_jar), descriptor, version)
        for category in ("file", "folder"):
            overrides = read_overrides(component, category)
            rules, (default_enabled, user_enabled, user_disabled) = read_rules(association_jar, category, overrides)
            assets[f"{category}_rules.tsv"] = render_tsv(category, rules, assets)
            print(f"{category.title()} rules: {default_enabled} default-enabled, {user_enabled} user-enabled, "
                  f"{user_disabled} user-disabled, {len(rules)} written")

    archive_date = datetime.fromtimestamp(association_path.stat().st_mtime, timezone.utc).date()
    command = shlex.join(["python3", SCRIPT_PATH, *sys.argv[1:]])
    source = [f"Atom Material Icons {version}", f"Source archive date (UTC): {archive_date}"]
    source.extend(f"SHA-256 {path.name}: {sha256(path)}" for path in (association_path, common_path))
    source.append(f"Command: {command}")
    assets["SOURCE.txt"] = ("\n".join(source) + "\n").encode("utf-8")
    total_bytes = sum(map(len, assets.values()))
    if total_bytes > MAX_BYTES:
        raise ValueError(f"Import would write {total_bytes:,} bytes, exceeding {MAX_BYTES:,} bytes")

    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    for path, data in assets.items():
        destination = out / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(data)

    print("SVGs: " + ", ".join(f"{tree}={count}" for tree, count in svg_counts.items()))
    raster_counts = Counter(PurePosixPath(path).suffix.lower() for path in raster_paths)
    print(f"Patcher raster resources: {raster_counts['.png']} PNG, {raster_counts['.gif']} GIF")
    print(f"Total: {len(assets):,} files, {total_bytes:,} bytes")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ET.ParseError, BadZipFile, KeyError, ValueError) as error:
        sys.exit(f"Atom icon import failed: {error}")
