package io.github.aaronheno.binaryjson.core;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;

/** MessagePack, per https://github.com/msgpack/msgpack/blob/master/spec.md. Type names are the wire formats the spec uses. */
final class MsgPackDecoder extends Decoder {
  MsgPackDecoder(Input in) {
    super(in);
  }

  @Override
  protected void readTop(Node seq) throws IOException {
    value(seq, null, seq.children.size(), 0);
  }

  private Node value(Node p, String key, int index, int depth) throws IOException {
    long off = in.pos();
    int b = in.u8();
    if (b <= 0x7f) return number(p, key, index, "positive fixint", off, Integer.toString(b));
    if (b >= 0xe0) return number(p, key, index, "negative fixint", off, Integer.toString(b - 256));
    if (b <= 0x8f) return map(p, key, index, off, b & 0x0f, depth, "fixmap");
    if (b <= 0x9f) return array(p, key, index, off, b & 0x0f, depth, "fixarray");
    if (b <= 0xbf) return str(p, key, index, off, b & 0x1f, "fixstr");
    return switch (b) {
      case 0xc0 -> scalar(p, key, index, "nil", off, "nil", "null");
      case 0xc2 -> scalar(p, key, index, "bool", off, "false", "false");
      case 0xc3 -> scalar(p, key, index, "bool", off, "true", "true");
      case 0xc4 -> bin(p, key, index, off, in.be(1), "bin 8");
      case 0xc5 -> bin(p, key, index, off, in.be(2), "bin 16");
      case 0xc6 -> bin(p, key, index, off, in.be(4), "bin 32");
      case 0xc7 -> ext(p, key, index, off, in.be(1), "ext 8");
      case 0xc8 -> ext(p, key, index, off, in.be(2), "ext 16");
      case 0xc9 -> ext(p, key, index, off, in.be(4), "ext 32");
      case 0xca -> {
        float f = Float.intBitsToFloat((int) in.be(4));
        yield scalar(p, key, index, "float 32", off, Float.toString(f), floatJson(f));
      }
      case 0xcb -> {
        double d = Double.longBitsToDouble(in.be(8));
        yield scalar(p, key, index, "float 64", off, Double.toString(d), doubleJson(d));
      }
      case 0xcc -> number(p, key, index, "uint 8", off, Long.toString(in.be(1)));
      case 0xcd -> number(p, key, index, "uint 16", off, Long.toString(in.be(2)));
      case 0xce -> number(p, key, index, "uint 32", off, Long.toString(in.be(4)));
      case 0xcf -> number(p, key, index, "uint 64", off, Long.toUnsignedString(in.be(8)));
      case 0xd0 -> number(p, key, index, "int 8", off, Byte.toString((byte) in.be(1)));
      case 0xd1 -> number(p, key, index, "int 16", off, Short.toString((short) in.be(2)));
      case 0xd2 -> number(p, key, index, "int 32", off, Integer.toString((int) in.be(4)));
      case 0xd3 -> number(p, key, index, "int 64", off, Long.toString(in.be(8)));
      case 0xd4 -> ext(p, key, index, off, 1, "fixext 1");
      case 0xd5 -> ext(p, key, index, off, 2, "fixext 2");
      case 0xd6 -> ext(p, key, index, off, 4, "fixext 4");
      case 0xd7 -> ext(p, key, index, off, 8, "fixext 8");
      case 0xd8 -> ext(p, key, index, off, 16, "fixext 16");
      case 0xd9 -> str(p, key, index, off, in.be(1), "str 8");
      case 0xda -> str(p, key, index, off, in.be(2), "str 16");
      case 0xdb -> str(p, key, index, off, in.be(4), "str 32");
      case 0xdc -> array(p, key, index, off, in.be(2), depth, "array 16");
      case 0xdd -> array(p, key, index, off, in.be(4), depth, "array 32");
      case 0xde -> map(p, key, index, off, in.be(2), depth, "map 16");
      case 0xdf -> map(p, key, index, off, in.be(4), depth, "map 32");
      default -> throw new DecodeException(off, "byte 0xc1 is never used in MessagePack");
    };
  }

  private Node str(Node p, String key, int index, long off, long n, String type) throws IOException {
    return scalar(p, key, index, type, off, utf8(take(n, off), n), null);
  }

  private Node bin(Node p, String key, int index, long off, long n, String type) throws IOException {
    byte[] b = take(n, off);
    return scalar(p, key, index, type, off, hex(b, n), binJson(b, n, 0));
  }

  // counts are never preallocated: a hostile count stops at the end of the data or the item limit
  private Node array(Node p, String key, int index, long off, long n, int depth, String type) throws IOException {
    depth(depth, off);
    Node a = add(p, Node.Kind.ARRAY, key, index, type, off);
    for (int i = 0; i < n; i++) value(a, null, i, depth + 1);
    a.length = in.pos() - off;
    return a;
  }

  private Node map(Node p, String key, int index, long off, long n, int depth, String type) throws IOException {
    depth(depth, off);
    Node m = add(p, Node.Kind.MAP, key, index, type, off);
    Node keys = new Node(Node.Kind.ARRAY, null, -1, "keys", off);
    for (long i = 0; i < n; i++) {
      keys.children.clear();
      int counted = nodes;
      value(keys, null, -1, depth + 1);
      nodes = counted;
      value(m, label(keys.children.get(0)), -1, depth + 1);
    }
    m.length = in.pos() - off;
    return m;
  }

  private Node ext(Node p, String key, int index, long off, long n, String wire) throws IOException {
    int t = (byte) in.u8();
    byte[] d = take(n, off);
    if (t == -1) {
      String iso = timestamp(d);
      if (iso != null) return scalar(p, key, index, "timestamp (" + wire + ", type -1)", off, iso, dateJson(iso));
    }
    return scalar(p, key, index, wire + ", type " + t, off, hex(d, n),
        "{\"$ext\": {\"type\": " + t + ", \"base64\": \"" + Base64.getEncoder().encodeToString(d) + "\"}}");
  }

  /** The three timestamp layouts of extension type -1; null when the payload is not a valid timestamp. */
  private static String timestamp(byte[] d) {
    long sec, nsec;
    if (d.length == 4) {
      sec = be(d, 0, 4);
      nsec = 0;
    } else if (d.length == 8) {
      long v = be(d, 0, 8);
      nsec = v >>> 34;
      sec = v & 0x3_FFFF_FFFFL;
    } else if (d.length == 12) {
      nsec = be(d, 0, 4);
      sec = be(d, 4, 8);
    } else {
      return null;
    }
    if (nsec > 999_999_999) return null;
    try {
      return Instant.ofEpochSecond(sec, nsec).toString();
    } catch (DateTimeException e) {
      return null;
    }
  }

  private static long be(byte[] d, int from, int n) {
    long v = 0;
    for (int i = from; i < from + n; i++) v = (v << 8) | (d[i] & 0xff);
    return v;
  }
}
