"""Refresh the shared shard aliases from a local NEU attribute_shards.json file.

Usage: python tools/generate-shard-mappings.py /path/to/attribute_shards.json
Source: NotEnoughUpdates/NotEnoughUpdates-REPO, constants/attribute_shards.json.
No network access is needed. Bazaar aliases never replace auction variant IDs.
"""
import json
import sys
from pathlib import Path

catalogue = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
aliases = {}
for definition in catalogue["attributes"]:
    product = definition.get("bazaarName")
    if not product:
        continue
    ability = definition.get("internalName", "").split(";")[0]
    creature = "ATTRIBUTE_SHARD_" + definition.get("displayName", "").upper().replace(" ", "_")
    for alias in (ability, creature):
        if alias and alias != "ATTRIBUTE_SHARD_":
            aliases[alias] = product

target = Path(__file__).resolve().parents[1] / "src/main/java/dev/vy/pricing/ShardMappings.java"
source = target.read_text(encoding="utf-8")
start = source.index("Map.ofEntries(") + len("Map.ofEntries(")
end = source.index(");", start)
entries = ",\n".join("        Map.entry(" + json.dumps(alias) + ", " + json.dumps(product) + ")"
                     for alias, product in sorted(aliases.items()))
target.write_text(source[:start] + "\n" + entries + source[end:], encoding="utf-8")
print(f"Generated {len(aliases)} aliases")
