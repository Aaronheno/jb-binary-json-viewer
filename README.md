# MessagePack, CBOR & BSON Viewer

A plugin for JetBrains IDEs that opens MessagePack, CBOR and BSON files as a read-only tree and as pretty-printed JSON text.

- MessagePack (`.msgpack`, `.mpk`): every wire format, including str/bin, extension types and the timestamp extension (type -1), shown as an ISO date-time.
- CBOR (`.cbor`, RFC 8949): all major types, indefinite lengths, half, single and double floats, simple values and tags. Tags 0/1 (date-time), 2/3 (bignum), 32 (URI), 37 (UUID) and 55799 (self-describe) are decoded. Other tags show their number and raw content.
- BSON (`.bson`): every element type of the current spec, including Decimal128, ObjectId, dates, binary subtypes (UUIDs shown as text), regex, timestamp, int64, min/max key and the deprecated types.
- Files that hold several values back to back (MessagePack streams, CBOR sequences, mongodump output) are shown as a sequence.
- Each item in the tree shows the key, value, wire type, byte offset and length. Right-click to copy a value, its JSON path, or the item as JSON. The filter field narrows the tree by key or value.
- Malformed or truncated files show everything decoded up to the error, and the byte offset where it failed.

## What it does not do

- It does not edit or save files.
- It does not detect the format from content. The file extension decides.
- The JSON text is an approximation. Values JSON cannot hold are written in MongoDB extended-JSON style, and non-string map keys become strings. Legacy BSON UUIDs (subtype 3) are shown in stored byte order.
- Large files are decoded up to 200,000 items or 32 MB of values. Single strings and binaries keep their first 64 KB, and the JSON text stops at 2,000,000 characters. The tree lists the first 10,000 items of each array, map or sequence, then one row with the number left out; the JSON text includes the rest, up to its 2,000,000-character limit. The viewer says when a limit applies.

## Install

In the IDE: **Settings | Plugins | Marketplace**, search for "MessagePack, CBOR & BSON Viewer" and press Install. The plugin's page is on the [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37272-messagepack-cbor--bson-viewer). To use your own build instead, build the zip (below) and use **Settings | Plugins | gear icon | Install Plugin from Disk** with the file from `build/distributions`.

## Build

Needs JDK 21.

```
./gradlew buildPlugin
```

The plugin archive is written to `build/distributions`.

## Licence

MIT. See `LICENSE`.
