package io.github.aaronheno.binaryjson.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;

/** CBOR, RFC 8949: all major types, indefinite lengths, tags, simple values and floats. */
final class CborDecoder extends Decoder {
  private static final int BREAK = 0xff;
  /** Payload of the byte string decoded last, so a tag can read its content. */
  private byte[] lastBytes;
  private long lastBytesTotal;

  CborDecoder(Input in) {
    super(in);
  }

  @Override
  protected void readTop(Node seq) throws IOException {
    value(seq, null, seq.children.size(), 0);
  }

  private Node value(Node p, String key, int index, int depth) throws IOException {
    long off = in.pos();
    return item(p, key, index, depth, off, in.u8());
  }

  private long arg(int ai, long off) throws IOException {
    if (ai < 24) return ai;
    return switch (ai) {
      case 24 -> in.be(1);
      case 25 -> in.be(2);
      case 26 -> in.be(4);
      case 27 -> in.be(8);
      case 31 -> throw new DecodeException(off, "indefinite length is not allowed for this major type");
      default -> throw new DecodeException(off, "reserved additional information value " + ai);
    };
  }

  private Node item(Node p, String key, int index, int depth, long off, int ib) throws IOException {
    int major = ib >>> 5, ai = ib & 31;
    switch (major) {
      case 0:
        return number(p, key, index, "unsigned int", off, Long.toUnsignedString(arg(ai, off)));
      case 1: {
        long n = arg(ai, off);
        String v = n >= 0 ? Long.toString(-1 - n) : new BigInteger(Long.toUnsignedString(n)).not().toString();
        return number(p, key, index, "negative int", off, v);
      }
      case 2:
      case 3:
        return string(p, key, index, off, ib);
      case 4: {
        depth(depth, off);
        Node a = add(p, Node.Kind.ARRAY, key, index, ai == 31 ? "array (indefinite)" : "array", off);
        if (ai == 31) {
          for (int i = 0; ; i++) {
            long o = in.pos();
            int b = in.u8();
            if (b == BREAK) break;
            item(a, null, i, depth + 1, o, b);
          }
        } else {
          long n = arg(ai, off);
          if (n < 0) throw new DecodeException(off, "array declares " + Long.toUnsignedString(n) + " items");
          for (int i = 0; i < n; i++) value(a, null, i, depth + 1); // never preallocated: stops at the end of the data or the item limit
        }
        a.length = in.pos() - off;
        return a;
      }
      case 5: {
        depth(depth, off);
        Node m = add(p, Node.Kind.MAP, key, index, ai == 31 ? "map (indefinite)" : "map", off);
        Node keys = new Node(Node.Kind.ARRAY, null, -1, "keys", off);
        long n = ai == 31 ? -1 : arg(ai, off);
        if (ai != 31 && n < 0) throw new DecodeException(off, "map declares " + Long.toUnsignedString(n) + " entries");
        for (long i = 0; ai == 31 || i < n; i++) {
          long o = in.pos();
          int b = in.u8();
          if (ai == 31 && b == BREAK) break;
          keys.children.clear();
          int counted = nodes;
          item(keys, null, -1, depth + 1, o, b);
          nodes = counted;
          value(m, label(keys.children.get(0)), -1, depth + 1);
        }
        m.length = in.pos() - off;
        return m;
      }
      case 6: {
        long tag = arg(ai, off);
        depth(depth, off);
        Node t = add(p, Node.Kind.TAG, key, index, tagName(tag), off);
        t.tag = tag;
        lastBytes = null;
        Node c = value(t, null, -1, depth + 1);
        describe(t, c);
        t.length = in.pos() - off;
        return t;
      }
      default:
        return simple(p, key, index, off, ai);
    }
  }

  private Node string(Node p, String key, int index, long off, int ib) throws IOException {
    int major = ib >>> 5;
    boolean text = major == 3;
    byte[] data;
    long total;
    if ((ib & 31) == 31) {
      ByteArrayOutputStream acc = new ByteArrayOutputStream();
      total = 0;
      while (true) {
        long co = in.pos();
        int cb = in.u8();
        if (cb == BREAK) break;
        if (cb >>> 5 != major || (cb & 31) == 31) {
          throw new DecodeException(co, "a chunk of an indefinite-length " + (text ? "text" : "byte") + " string must be a definite-length " + (text ? "text" : "byte") + " string");
        }
        long n = arg(cb & 31, co);
        acc.writeBytes(take(n, co, MAX_KEEP - acc.size()));
        total += n;
      }
      data = acc.toByteArray();
    } else {
      total = arg(ib & 31, off);
      data = take(total, off);
    }
    String type = (text ? "text" : "bytes") + ((ib & 31) == 31 ? " (indefinite)" : "");
    if (text) return scalar(p, key, index, type, off, utf8(data, total), null);
    lastBytes = data;
    lastBytesTotal = total;
    return scalar(p, key, index, type, off, hex(data, total), binJson(data, total, 0));
  }

  private Node simple(Node p, String key, int index, long off, int ai) throws IOException {
    switch (ai) {
      case 20: return scalar(p, key, index, "false", off, "false", "false");
      case 21: return scalar(p, key, index, "true", off, "true", "true");
      case 22: return scalar(p, key, index, "null", off, "null", "null");
      case 23: return scalar(p, key, index, "undefined", off, "undefined", "{\"$undefined\": true}");
      case 24: {
        int v = in.u8();
        if (v < 32) throw new DecodeException(off, "simple value " + v + " must use the one-byte form");
        return scalar(p, key, index, "simple", off, "simple(" + v + ")", "{\"$simple\": " + v + "}");
      }
      case 25: {
        float f = Float.float16ToFloat((short) in.be(2));
        return scalar(p, key, index, "float 16", off, Float.toString(f), floatJson(f));
      }
      case 26: {
        float f = Float.intBitsToFloat((int) in.be(4));
        return scalar(p, key, index, "float 32", off, Float.toString(f), floatJson(f));
      }
      case 27: {
        double d = Double.longBitsToDouble(in.be(8));
        return scalar(p, key, index, "float 64", off, Double.toString(d), doubleJson(d));
      }
      case 31: throw new DecodeException(off, "unexpected break code (0xff)");
      default:
        if (ai > 24) throw new DecodeException(off, "reserved additional information value " + ai + " for major type 7");
        return scalar(p, key, index, "simple", off, "simple(" + ai + ")", "{\"$simple\": " + ai + "}");
    }
  }

  private static String tagName(long tag) {
    String what = tag == 0 ? "date/time" : tag == 1 ? "epoch date/time" : tag == 2 ? "positive bignum"
        : tag == 3 ? "negative bignum" : tag == 32 ? "URI" : tag == 37 ? "UUID" : tag == 55799 ? "self-describe CBOR" : null;
    return "tag " + Long.toUnsignedString(tag) + (what == null ? "" : " (" + what + ")");
  }

  /** Decodes the content of the common tags; other tags keep their raw content. */
  private void describe(Node t, Node c) {
    boolean isText = c.type.startsWith("text") && !c.text.endsWith(CLIP);
    boolean isBytes = c.type.startsWith("bytes") && lastBytes != null && lastBytes.length == lastBytesTotal;
    long tag = t.tag;
    if (tag == 0 && isText) {
      t.text = c.text;
      t.json = dateJson(c.text);
    } else if (tag == 1 && c.kind == Node.Kind.SCALAR) {
      String iso = epoch(c);
      if (iso != null) {
        t.text = iso;
        t.json = dateJson(iso);
      }
    } else if ((tag == 2 || tag == 3) && isBytes) {
      BigInteger v = new BigInteger(1, lastBytes);
      t.text = (tag == 3 ? v.not() : v).toString();
      t.json = t.text;
    } else if (tag == 32 && isText) {
      t.text = c.text;
      t.json = Json.quote(c.text);
    } else if (tag == 37 && isBytes && lastBytes.length == 16) {
      t.text = uuid(lastBytes);
      t.json = "{\"$uuid\": \"" + t.text + "\"}";
    }
  }

  private static String epoch(Node c) {
    try {
      if (c.type.startsWith("float")) {
        BigDecimal s = new BigDecimal(c.text);
        BigDecimal whole = s.setScale(0, java.math.RoundingMode.FLOOR);
        return Instant.ofEpochSecond(whole.longValueExact(), s.subtract(whole).movePointRight(9).longValue()).toString();
      }
      if (c.type.endsWith("int")) return Instant.ofEpochSecond(Long.parseLong(c.text)).toString();
    } catch (NumberFormatException | ArithmeticException | DateTimeException e) {
      // out of range or not a number: leave the tag undecoded
    }
    return null;
  }
}
