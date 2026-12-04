"""Build Magic Hound's operation table and packaged catalog from the message library."""
import argparse
import gzip
import json
from pathlib import Path
import sqlite3

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "src/main/resources/catalog"
GENERATED = ROOT / "src/main/java/org/magichound/catalog/GateOperations.java"


def dispatch(db, scheme):
    return db.execute("""
        SELECT selector, resolved_label, message_id
        FROM dispatch_entry JOIN scheme USING (scheme_id)
        WHERE scheme_ref = ? ORDER BY selector
    """, (scheme,)).fetchall()


def arguments(db):
    bindings = {}
    for scheme, position, name, kind, path in db.execute("""
        SELECT scheme_id, position, name, input_kind, source_path
        FROM argument_binding JOIN argument_source USING (scheme_id, position)
        ORDER BY scheme_id, position, input_kind
    """):
        args = bindings.setdefault(scheme, {})
        args.setdefault(position, {"name": name, "sources": {}})["sources"][kind] = json.loads(path)
    return {key: list(args.values()) for key, args in bindings.items()}


def collect(db):
    types = []
    previews = {}
    for mid, pos, label in db.execute("""
        SELECT k.message_id, k.argument_position, coalesce(k.label,b.name)
        FROM message_key_argument k JOIN argument_binding b
        ON b.scheme_id=k.argument_scheme_id AND b.position=k.argument_position
        ORDER BY k.message_id,k.display_order
    """):
        previews.setdefault(mid, []).append({"position": pos, "label": label})
    for mid, title, tag, scheme, path in db.execute("""
        SELECT message.message_id, message.display_name, full_tag, argument_scheme_id, message.argument_input_path
        FROM message_index JOIN message ON message.message_id=message_index.message_id
        WHERE message.system IN ('Gate','MMO') ORDER BY message.message_id
    """):
        types.append(dict(id=mid, title=title, tag=tag, scheme=scheme or 0,
                          input=json.loads(path) if path else [], previews=previews.get(mid, [])))
    methods, names, operations = {}, {}, []
    for direction in ("c2s", "s2c"):
        prefix = "dispatch-gate-" + direction + "-"
        methods[direction] = {name: mid for name, _, mid in dispatch(db, prefix + "entity-method")}
        names[direction] = [name for name, _, _ in dispatch(db, prefix + "rpc-names")]
        for ordinal, name, body in db.execute("""
            SELECT selector,resolved_label,message_full_name FROM scheme s
            JOIN dispatch_entry e USING(scheme_id)
            JOIN classification_step c ON c.step_id=e.next_step_id
            JOIN protobuf_scheme p ON p.scheme_id=c.scheme_id
            WHERE s.scheme_ref=? ORDER BY selector
        """, (prefix + "frame-op",)):
            operations.append((direction, ordinal, name, body))
    assert types and operations and all(methods.values()) and all(names.values())
    steps = {sid: dict(scheme=scheme, kind=kind, path=json.loads(path), output=out,
                       next=next_id, message=mid)
             for sid, scheme, kind, path, out, next_id, mid in db.execute('''
                 SELECT step_id,scheme_ref,kind,input_path,output_name,next_step_id,message_id
                 FROM classification_step JOIN scheme USING(scheme_id)''')}
    tables = {}
    for scheme, selector, label, mid, next_id in db.execute('''
            SELECT scheme_ref,selector,resolved_label,message_id,next_step_id
            FROM dispatch_entry JOIN scheme USING(scheme_id)
            WHERE scheme_ref LIKE 'dispatch-mmo-%' '''):
        tables.setdefault(scheme, {})[str(selector)] = dict(label=label, message=mid, next=next_id)
    expansions = {}
    for mid, name, path, cardinality, output, step in db.execute('SELECT * FROM message_expansion'):
        expansions.setdefault(mid, []).append(dict(name=name, path=json.loads(path),
            cardinality=cardinality, output=output, step=step))
    # Shared Gate calls can enter purpose-specific dispatch before falling back to Gate.
    scoped = {}
    for direction in ('c2s', 's2c'):
        scoped[direction] = dict(db.execute('''SELECT selector,next_step_id FROM dispatch_entry
            JOIN scheme USING(scheme_id) WHERE scheme_ref=? AND next_step_id IS NOT NULL''',
            ('dispatch-gate-' + direction + '-entity-method',)))
    return dict(types=types, methods=methods, names=names, bindings=arguments(db),
                steps=steps, tables=tables, expansions=expansions, scoped=scoped), operations


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("database", type=Path)
    path = parser.parse_args().database.resolve()
    with sqlite3.connect(path.as_uri() + "?mode=ro", uri=True) as db:
        db.execute("BEGIN")
        catalog, operations = collect(db)
        descriptor, = db.execute("""
            SELECT descriptor_bytes FROM protobuf_descriptor_set WHERE name='gateway-client'
        """).fetchone()
    lines = ["// Generated by tools/import_catalog.py", "package org.magichound.catalog;", "",
             "import java.util.List;", "", "public final class GateOperations {",
             "    private GateOperations() {}", "",
             "    public record Operation(String direction, int ordinal, String name, String body) {}",
             "    public static final List<Operation> ALL = List.of("]
    rows = [f'        new Operation({json.dumps(d)}, {i}, {json.dumps(n)}, {json.dumps(b)})'
            for d, i, n, b in operations]
    lines.extend([",\n".join(rows) + ");", "}", ""])
    GENERATED.parent.mkdir(parents=True, exist_ok=True)
    RESOURCES.mkdir(parents=True, exist_ok=True)
    GENERATED.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    (RESOURCES / "gateway.pb").write_bytes(descriptor)
    payload = json.dumps(catalog, ensure_ascii=True, separators=(",", ":")).encode()
    (RESOURCES / "messages.json.gz").write_bytes(gzip.compress(payload, mtime=0))
    print(f"Imported {len(catalog['types'])} Gate/MMO message types and {len(operations)} Gate operations.")


if __name__ == "__main__":
    main()
