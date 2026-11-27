#!/usr/bin/env python3
"""Checks whether removing bundled plugins breaks the plugins that stay.

Reads META-INF/plugin.xml and the content module descriptors of every plugin in an
installed LightJet app, and reports each remaining plugin that needs a removed plugin.
It looks at required dependencies only: <depends> without optional="true",
<dependencies><plugin/> and <module/>, and the dependencies of required or embedded
content modules. Optional parts of a remaining plugin simply do not load.

Usage:
  python3 -I docs/lightjet-plugin-deps.py <app> check <dir,dir,...>
  python3 -I docs/lightjet-plugin-deps.py <app> rdeps
<dir> is a folder name under <app>/Contents/plugins, for example featuresTrainer.
`check` prints nothing but "OK" when the removal is safe.
`rdeps` prints, for every plugin, the plugins that require it.
"""
import glob
import os
import sys
import zipfile
import xml.etree.ElementTree as ET


def parse(data):
  try:
    return ET.fromstring(data)
  except ET.ParseError:
    return None


def load(app):
  contents = os.path.join(app, 'Contents')
  plugins, module_xml, core = {}, {}, set()
  plugins_dir = os.path.join(contents, 'plugins')
  for d in sorted(os.listdir(plugins_dir)):
    lib = os.path.join(plugins_dir, d, 'lib')
    if not os.path.isdir(lib):
      continue
    for jar in glob.glob(lib + '/**/*.jar', recursive=True):
      try:
        z = zipfile.ZipFile(jar)
      except zipfile.BadZipFile:
        continue
      for n in z.namelist():
        if n == 'META-INF/plugin.xml':
          x = parse(z.read(n))
          if x is not None:
            plugins[d] = x
        elif n.endswith('.xml') and '/' not in n and (n.startswith('intellij.') or n.startswith('kotlin.')):
          module_xml[n[:-4]] = z.read(n)
  for jar in glob.glob(os.path.join(contents, 'lib') + '/**/*.jar', recursive=True):
    try:
      z = zipfile.ZipFile(jar)
    except zipfile.BadZipFile:
      continue
    for n in z.namelist():
      if n.endswith('.xml') and '/' not in n and n.startswith('intellij.'):
        core.add(n[:-4])
  return plugins, module_xml, core


def deps_of(x):
  result = [e.text.strip() for e in x.findall('depends') if e.get('optional') != 'true' and e.text]
  for ds in x.findall('dependencies'):
    result += ['plugin:' + e.get('id') for e in ds.findall('plugin')]
    result += ['module:' + e.get('name') for e in ds.findall('module')]
  return result


def build_graph(app):
  plugins, module_xml, core = load(app)
  id_to_dir, module_to_dir, required = {}, {}, {}
  for d, x in plugins.items():
    pid = (x.findtext('id') or x.findtext('name') or '').strip()
    id_to_dir[pid] = d
    for alias in x.findall('module'):
      if alias.get('value'):
        id_to_dir[alias.get('value')] = d
  for d, x in plugins.items():
    deps = deps_of(x)
    for c in x.iter('content'):
      for m in c.findall('module'):
        name = m.get('name').split('/')[0]
        module_to_dir[name] = d
        if m.get('loading', 'optional') in ('required', 'embedded'):
          mx = parse(module_xml.get(name, b''))
          if mx is not None:
            deps += deps_of(mx)
    required[d] = deps

  def owner(dep):
    if dep.startswith('module:'):
      name = dep[len('module:'):]
      return None if name in core else module_to_dir.get(name)
    return id_to_dir.get(dep[len('plugin:'):] if dep.startswith('plugin:') else dep)

  graph = {d: {o for o in map(owner, deps) if o and o != d} for d, deps in required.items()}
  return graph


def main():
  if len(sys.argv) < 3:
    print(__doc__)
    sys.exit(2)
  graph = build_graph(sys.argv[1])
  if sys.argv[2] == 'check':
    remove = set(sys.argv[3].split(','))
    unknown = remove - graph.keys()
    if unknown:
      print('not in the app:', ', '.join(sorted(unknown)))
    bad = {d: sorted(graph[d] & remove) for d in graph if d not in remove and graph[d] & remove}
    for d, needs in sorted(bad.items()):
      print(f'{d} requires {", ".join(needs)}')
    if not bad and not unknown:
      print('OK')
    sys.exit(1 if bad or unknown else 0)
  elif sys.argv[2] == 'rdeps':
    rev = {}
    for d, needs in graph.items():
      for n in needs:
        rev.setdefault(n, set()).add(d)
    for d in sorted(rev):
      print(f'{d} <- {", ".join(sorted(rev[d]))}')


if __name__ == '__main__':
  main()
