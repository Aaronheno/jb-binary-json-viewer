"""Writes test fixtures with the reference Python libraries.

Run from the project root:
  uv run --with msgpack --with cbor2 --with pymongo python tools/make_fixtures.py
"""
import datetime
import os
import uuid

import bson
import cbor2
import msgpack
from bson import Binary, Code, Decimal128, Int64, MaxKey, MinKey, ObjectId, Regex, Timestamp

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "test", "resources", "fixtures")
os.makedirs(OUT, exist_ok=True)
UTC = datetime.timezone.utc
U = uuid.UUID("12345678-1234-5678-1234-567812345678")


def write(name, data):
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(data)
    print(name, len(data), "bytes")


# MessagePack: one rich map, then two more top-level values (a sequence).
mp = {
    "name": "Ada",
    "age": 36,
    "neg": -129,
    "big": 2**64 - 1,
    "pi": 3.14159,
    "ok": True,
    "nothing": None,
    "raw": b"\x00\x01\xfe\xff",
    "tags": ["x", "y", 1.5],
    "when": msgpack.Timestamp(1700000000, 123456789),
    "ts32": msgpack.Timestamp(1700000000, 0),
    "ts96": msgpack.Timestamp(-86400, 5),
    "ext": msgpack.ExtType(5, b"abc"),
    1: "int key",
    "nested": {"deep": [[1, [2, [3]]]]},
}
write("sample.msgpack", msgpack.packb(mp) + msgpack.packb([1, 2, 3]) + msgpack.packb("third"))

# CBOR: self-described map with the common tags, then two more top-level items (a CBOR sequence).
cb = {
    "text": "héllo",
    "uint": 1000000,
    "neg": -500,
    "bytes": b"\x01\x02\x03",
    "half": 1.5,
    "double": 1.1,
    "list": [1, [2, 3]],
    "t": True,
    "n": None,
    "undef": cbor2.undefined,
    "simple": cbor2.CBORSimpleValue(99),
    "date": datetime.datetime(2024, 1, 2, 3, 4, 5, tzinfo=UTC),
    "epoch": cbor2.CBORTag(1, 1700000000),
    "bignum": 2**80,
    "negbig": -(2**80),
    "uri": cbor2.CBORTag(32, "https://example.com/a?b=c"),
    "uuid": U,
    "other": cbor2.CBORTag(1234, "x"),
    1: "int key",
}
write("sample.cbor",
      cbor2.dumps(cbor2.CBORTag(55799, cb), canonical=True) + cbor2.dumps([1, 2]) + cbor2.dumps("third"))

# BSON: three documents back to back, as mongodump writes a collection.
docs = [
    {
        "_id": ObjectId("65a1b2c3d4e5f60718293a4b"),
        "name": "Ada",
        "n32": 42,
        "n64": Int64(2**40),
        "dbl": 2.5,
        "dec": Decimal128("12345.6789"),
        "when": datetime.datetime(2024, 1, 2, 3, 4, 5, 678000, tzinfo=UTC),
        "ok": True,
        "none": None,
        "arr": [1, "two", {"three": 3}],
        "sub": {"a": {"b": "c"}},
        "bin": Binary(b"\x00\x01\x02", 0),
        "uuid": Binary.from_uuid(U),
        "md5": Binary(bytes(range(16)), 5),
        "re": Regex("^ab+c$", "i"),
        "ts": Timestamp(1700000000, 7),
        "min": MinKey(),
        "max": MaxKey(),
        "code": Code("function(){return 1;}"),
        "codews": Code("function(){return x;}", {"x": 1}),
    },
    {"_id": ObjectId("65a1b2c3d4e5f60718293a4c"), "name": "Grace"},
    {"_id": 3, "name": "Linus", "tags": []},
]
write("sample.bson", b"".join(bson.encode(d) for d in docs))

# Decimal128 edge cases: the test compares against the reference library's own string form.
decs = ["0", "-0", "1.5", "-12345.6789", "1E+3", "1.23E-10", "0.000001", "0.0000001", "Infinity", "-Infinity",
        "NaN", "9.999999999999999999999999999999999E+6144", "1E-6176", "100"]
d = {f"d{i}": Decimal128(s) for i, s in enumerate(decs)}
write("decimals.bson", bson.encode(d))
for k, v in d.items():
    print(k, str(v))
