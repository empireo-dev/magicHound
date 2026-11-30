# Schema archive

## Purpose

The schema archive is an independent project. It supplies definitions for MagicHound, future server work, and research tools. People can browse the sources directly and tools can read them to build indexes, generate code, or export SQLite as needed.

## Organization

Use regular, human-readable text and organize flow-specific definitions by message system. Keep recovered Protobuf layouts in their native `.proto` format where available. Store links between wire definitions, operations, and game objects as text mappings. The exact mapping syntax and file granularity are open. MagicHound adapts these definitions to its internal model as the archive evolves.

Partial definitions are welcome. A field, argument, or relationship can remain explicitly unknown without assigning a draft or completion status to its whole definition. Semantic tags and pointers to useful preview fields belong in the archive. Consumers use the parts relevant to them.

## Definition and mapping names

Keep the original Protobuf message names and use qualified names in references where available. A candidate filename convention for mappings is `TargetClass-SourceType`, with the target class first for browsing. For example, `ClientAvatar-EntityInfo` could name a mapping whose source reference is the initializer carried in `EntityInfo.info` for the Gate create-entity operation. The mapping content identifies the source, target, and applicable operation or payload path explicitly. Add a qualifier to the filename only if two mappings would otherwise share a name.

## Conversions

Mappings can describe conversions from the start. Express simple transformations as structured data when practical, and allow references to the relevant Python function or source as evidence for more complex conversions. The mechanism for representing and running a supported conversion is open. Recovered Python is reference material and is treated as data by MagicHound.

## Gate as the first example

The Gate processor handles framing and flow-specific dispatch logic in code. Once it has a readable Gate frame, the outer operation and direction identify the Protobuf payload type. In the reported reference session, the incoming `create_entity` operation uses `EntityInfo`. Its entity type distinguishes the object being created, and its `info` field carries initializer data. The observed account and avatar creation use the same outer payload type. Entity RPCs are another kind of operation. They use an `EntityMessage` envelope with a separate method reference and MessagePack arguments.

A first set of archive entries could describe the links the example needs:

| Definition | What it describes |
| --- | --- |
| Gate operation | Direction, operation identifier, payload definition, and observed role such as creating an entity or dispatching an entity RPC. |
| Wire payload | Field layout of a Protobuf envelope or the known shape of an embedded payload. |
| Entity or class mapping | How initializer data or arguments relate to game fields. Record actual object fields and links to composed objects where known. |
| Semantic annotations | Tags and preview field pointers associated with the relevant definitions. |

These are candidate entries for Gate. The archive does not assume one Protobuf type per game class. Other message systems can introduce their own mappings as evidence becomes available.

## Packaging the Gate action table

The Schema Archive is the source of truth for Gate action IDs and the lookup from direction and action ID to operation and Protobuf payload type. MagicHound packages this lookup at build time. The preferred implementation generates Java lookup code from the archive records. The packaged app uses that lookup at runtime, and Java implements the operation handlers.

## Protobuf descriptors at runtime

Keep the `.proto` definitions as text in the Schema Archive. MagicHound uses a shared Java registry of runtime Protobuf descriptors and decodes payloads as `DynamicMessage` values. Each Gate action references a message descriptor by its fully qualified Protobuf name. Build the descriptor registry once, resolving imports before the descriptors that depend on them. Generated Java code for the Gate action lookup is independent of Protobuf message representation.

Operation handlers use Google's Java Protobuf API directly, including `DynamicMessage.parseFrom` for payload decoding.

Choosing which records to ship, how much RPC argument metadata to include, and how to package the archive outputs is a separate work item. One candidate is to compile the selected `.proto` sources and their imports with `protoc` into a binary `FileDescriptorSet` bundled in the application JAR.

## Proposed mapping structure

Use a small YAML file per meaningful mapping, such as one entity initializer or one RPC, and keep reusable game-class definitions in separate files. Each mapping identifies its source and target explicitly.

- A source is relative to a named decoded payload. Use Protobuf field numbers for Protobuf fields, dictionary keys for embedded dictionaries, and zero-based positions for RPC arguments. Known names can accompany numeric identifiers.
- A target is a game-field path or a handler argument. An RPC argument can have a known slot and type even if its name or eventual effect on an object is unknown.
- Define game-field types on the target class. A field that holds another object references that class definition. Inline shapes can describe anonymous data. Record source and target types separately where they differ, with a conversion or a conversion reference where known.

## Gate RPC argument mappings

An RPC mapping connects the arguments decoded from the Protobuf payload to the parameters of the actual handler call. It records defaults supplied by dispatch when the corresponding input is omitted. Preserve the transmitted argument list so the app can distinguish values received on the wire from defaults applied during interpretation.

## Avatar structure and feature groupings

Represent three relationships independently:

| Relationship | What the archive records |
| --- | --- |
| Inheritance and mixins | The ordered direct bases of the class. Method origin can identify a mixin even when the metaclass installs the method on the avatar. |
| Field associations | A field's real path and the mixins linked to it, such as known readers and writers. Feature views can group a field under a mixin and reference that same field from other groups. |
| Object composition | An attribute that holds an actual object, with a type reference to that object's class and mappings for its nested fields where known. |

The retained overlay has 125 direct bases and 130 entries in its method resolution order. The 513 constructor attributes are initialized on one avatar instance. For example, the archive can show `card_infos` under CardMember in a feature view while the field remains `ClientAvatar.card_infos`. The attribute `quest_info`, which holds a `QuestInfo` object, can have genuinely nested fields. These are observations about the client layout. Consumers can choose how to model their own state.

See the [class hierarchy report](https://chatgpt.com/library?file_id=libfile_0d45ce05c49c8191aa554e3df31626ca&account_id=personal) and [constructor field report](https://chatgpt.com/library?file_id=libfile_5ac21a4d430c819183496b7fc02d823f&account_id=personal).

### Candidate YAML layout

Use separate keys for the ordered `bases` list and the `fields` mapping. Game attribute names are keys only inside `fields`, so an attribute with the same name as a schema key can be represented directly. Each base references its reusable class definition. A field that holds a separate instance uses a class reference as its Python type. A field can also link to one or more bases as readers or writers independently of its type.

This example shows a subset of the avatar definition. The writer identifies the method where the field write was found. It provides a link from the field to the mixin for browsing. The operation that reaches the writer belongs in an operation mapping.

```yaml
class: ClientAvatar
bases:
  - ClientRole
  - CardMember
fields:
  quest_info:
    python_type: {class_ref: QuestInfo}
  card_infos:
    written_by: [CardMember.send_all_card]
```

Use qualified Python class names when known. Represent built-in Python types explicitly as data, including Python 2 distinctions such as `str` and `unicode`. Container types can include key, value, or element types when there is evidence for them. Leave a type unknown or absent where the evidence is incomplete. Record defaults separately from field types and preserve wire types separately in payload definitions. YAML structure represents the schema; class names and type descriptors are data for consumers.

## Operation-specific mappings

Keep the entity creation mapping separate from ordinary RPC mappings. For an operation, record the calls and assignments that the available evidence connects to that operation. Where an initializer invokes a helper on the same instance, record the call and its defining method if resolved. Record a field write as a result of entity creation only when the creation path establishes it.

For example, the reference capture shows `send_all_card` as a separate incoming RPC. The constructor report identifies `CardMember.send_all_card` as a writer of `ClientAvatar.card_infos`. This supports a writer association and a separate RPC mapping. Whether entity hydration also populates the field remains open.

Keep the instance field path separate from the class that defines a method writing to it. A base class can be used as a browsing path for its associated fields. Establish a common representation for operation effects after inspecting more examples.

## First archive slice: constructor mappings

The first archive slice records mappings supported directly by constructor code. For each assignment, record the constructor and source location, the source expression (such as an argument, a key path, or a literal default), and the actual target attribute path. Include the conversion or helper call when the code shows one. Record types only where supported by the assignment, a declaration, or other direct evidence.

An assignment from an initializer key establishes a link from that key to the target field. A literal or empty-container initialization establishes a default without establishing a wire mapping or the types of future container elements. If an assignment delegates to a helper, the entry can record the call and leave its internal mapping unknown until inspected.

The proposed class and mapping structure provides room for later research. Include the declared base classes when available and link fields to mixins where evidence already exists. Direct assignments can be added while other field associations and conversions remain open. Preserve the actual target attribute path in each constructor mapping.

## Open questions

- How to identify Gate and other flows from the input available to MagicHound.
- How deep to map the first entity initializer, how to express nested fields, and which conversion forms the first adapter should support.
- How to name and reference shared definitions across files and game versions.

See the [Gate protocol report](https://chatgpt.com/library?file_id=libfile_b31db71cd65c819180a45a8679ecd1ab&account_id=personal) and the [reference-session gameplay findings](https://chatgpt.com/library?file_id=libfile_cb457225a62881918147c30abe1b083c&account_id=personal).
