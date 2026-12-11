package io.github.aaronheno.binaryjson.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

/** BSON 1.1 (https://bsonspec.org/spec.html), including the deprecated element types. Several documents back to back are a sequence. */
final class BsonDecoder extends Decoder {
  private static final BigInteger MAX_COEFFICIENT = BigInteger.TEN.pow(34).subtract(BigInteger.ONE);

  BsonDecoder(Input in) {
    super(in);
  }

  @Override
  protected void readTop(Node seq) throws IOException {
    document(seq, null, seq.children.size(), in.pos(), in.pos() + in.remaining(), 0, false, "document");
  }

  /** Reads a document whose int32 size is at the current position; nodeOff is where its element started. */
  private Node document(Node p, String key, int index, long nodeOff, long outerEnd, int depth, boolean array, String type) throws IOException {
    long start = in.pos();
    long size = (int) in.le(4);
    if (size < 5) throw new DecodeException(start, "document size " + size + " is below the 5-byte minimum");
    depth(depth, start);
    Node d = add(p, array ? Node.Kind.ARRAY : Node.Kind.MAP, key, index, type, nodeOff);
    // a size beyond the available bytes (truncated file, hostile prefix) still decodes the elements that are there
    long available = outerEnd - start;
    long end = start + Math.min(size, available);
    for (int i = 0; ; i++) {
      long eoff = in.pos();
      if (eoff >= end) {
        throw new DecodeException(eoff, size > available
            ? "document at offset " + start + " declares " + size + " bytes but only " + available + " are available"
            : "document at offset " + start + " has no terminating zero byte inside its declared size of " + size);
      }
      int t = in.u8();
      if (t == 0) break;
      String name = cstring(end);
      element(d, array ? null : name, array ? i : -1, t, eoff, end, depth);
    }
    if (in.pos() != start + size) throw new DecodeException(start, "document declares " + size + " bytes but ends after " + (in.pos() - start));
    d.length = in.pos() - nodeOff;
    return d;
  }

  private void element(Node d, String k, int i, int t, long off, long end, int depth) throws IOException {
    switch (t) {
      case 0x01 -> {
        double v = Double.longBitsToDouble(in.le(8));
        scalar(d, k, i, "double", off, Double.toString(v), doubleJson(v));
      }
      case 0x02 -> scalar(d, k, i, "string", off, str(end, off), null);
      case 0x03 -> document(d, k, i, off, end, depth + 1, false, "document");
      case 0x04 -> document(d, k, i, off, end, depth + 1, true, "array");
      case 0x05 -> binary(d, k, i, off, end);
      case 0x06 -> scalar(d, k, i, "undefined (deprecated)", off, "undefined", "{\"$undefined\": true}");
      case 0x07 -> {
        String oid = hex(take(12, off), 12).replace(" ", "");
        scalar(d, k, i, "ObjectId", off, oid, "{\"$oid\": \"" + oid + "\"}");
      }
      case 0x08 -> {
        int b = in.u8();
        if (b > 1) throw new DecodeException(off, "boolean byte is " + b + ", not 0 or 1");
        scalar(d, k, i, "boolean", off, b == 1 ? "true" : "false", b == 1 ? "true" : "false");
      }
      case 0x09 -> {
        String iso = Instant.ofEpochMilli(in.le(8)).toString();
        scalar(d, k, i, "UTC datetime", off, iso, dateJson(iso));
      }
      case 0x0A -> scalar(d, k, i, "null", off, "null", "null");
      case 0x0B -> {
        String pattern = cstring(end), options = cstring(end);
        scalar(d, k, i, "regex", off, "/" + pattern + "/" + options,
            "{\"$regularExpression\": {\"pattern\": " + Json.quote(pattern) + ", \"options\": " + Json.quote(options) + "}}");
      }
      case 0x0C -> {
        String ns = str(end, off);
        String oid = hex(take(12, off), 12).replace(" ", "");
        scalar(d, k, i, "DBPointer (deprecated)", off, ns + " " + oid,
            "{\"$dbPointer\": {\"$ref\": " + Json.quote(ns) + ", \"$id\": {\"$oid\": \"" + oid + "\"}}}");
      }
      case 0x0D -> {
        String code = str(end, off);
        scalar(d, k, i, "JavaScript code", off, code, "{\"$code\": " + Json.quote(code) + "}");
      }
      case 0x0E -> {
        String sym = str(end, off);
        scalar(d, k, i, "symbol (deprecated)", off, sym, "{\"$symbol\": " + Json.quote(sym) + "}");
      }
      case 0x0F -> {
        long start = in.pos();
        long total = (int) in.le(4);
        depth(depth + 1, off);
        Node c = add(d, Node.Kind.MAP, k, i, "JavaScript code with scope (deprecated)", off);
        long codeOff = in.pos();
        scalar(c, "$code", -1, "string", codeOff, str(end, codeOff), null);
        document(c, "$scope", -1, in.pos(), end, depth + 2, false, "document");
        if (in.pos() - start != total) throw new DecodeException(start, "code with scope declares " + total + " bytes but has " + (in.pos() - start));
        c.length = in.pos() - off;
      }
      case 0x10 -> number(d, k, i, "int32", off, Integer.toString((int) in.le(4)));
      case 0x11 -> {
        long v = in.le(8);
        long inc = v & 0xFFFF_FFFFL, sec = v >>> 32;
        scalar(d, k, i, "timestamp", off, "t=" + sec + " i=" + inc + " (" + Instant.ofEpochSecond(sec) + ")",
            "{\"$timestamp\": {\"t\": " + sec + ", \"i\": " + inc + "}}");
      }
      case 0x12 -> number(d, k, i, "int64", off, Long.toString(in.le(8)));
      case 0x13 -> {
        long lo = in.le(8), hi = in.le(8);
        String v = decimal128(hi, lo);
        scalar(d, k, i, "Decimal128", off, v, "{\"$numberDecimal\": \"" + v + "\"}");
      }
      case 0xFF -> scalar(d, k, i, "min key", off, "MinKey", "{\"$minKey\": 1}");
      case 0x7F -> scalar(d, k, i, "max key", off, "MaxKey", "{\"$maxKey\": 1}");
      default -> throw new DecodeException(off, String.format("unknown element type 0x%02x", t));
    }
  }

  private void binary(Node d, String k, int i, long off, long end) throws IOException {
    long n = (int) in.le(4);
    int sub = in.u8();
    if (n < 0 || n > end - in.pos()) throw new DecodeException(off, "binary length " + n + " runs past the end of its document");
    byte[] b = take(n, off);
    String name = switch (sub) {
      case 0 -> "generic";
      case 1 -> "function";
      case 2 -> "old binary";
      case 3 -> "UUID, legacy";
      case 4 -> "UUID";
      case 5 -> "MD5";
      case 6 -> "encrypted";
      case 7 -> "compressed column";
      case 8 -> "sensitive";
      case 9 -> "vector";
      default -> sub >= 0x80 ? String.format("user-defined 0x%02x", sub) : String.format("subtype 0x%02x", sub);
    };
    String type = "binary (" + name + ")";
    if (sub == 4 && n == 16) scalar(d, k, i, type, off, uuid(b), "{\"$uuid\": \"" + uuid(b) + "\"}");
    // shortcut: legacy UUIDs (subtype 3) are shown in stored byte order, add a Java/C#/Python byte-order choice if asked
    else if (sub == 3 && n == 16) scalar(d, k, i, type, off, uuid(b) + " (stored byte order)", binJson(b, n, sub));
    else scalar(d, k, i, type, off, hex(b, n), binJson(b, n, sub));
  }

  private String str(long end, long off) throws IOException {
    long n = (int) in.le(4);
    if (n < 1) throw new DecodeException(off, "string length " + n + " is below the minimum of 1");
    if (n > end - in.pos()) throw new DecodeException(off, "string length " + n + " runs past the end of its document");
    byte[] b = take(n - 1, off);
    if (in.u8() != 0) throw new DecodeException(in.pos() - 1, "string is not terminated by a zero byte");
    return utf8(b, n - 1);
  }

  private String cstring(long end) throws IOException {
    long start = in.pos();
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    long n = 0;
    while (true) {
      if (in.pos() >= end) throw new DecodeException(start, "name has no terminating zero byte inside its document");
      int c = in.u8();
      if (c == 0) break;
      if (n++ < MAX_KEEP) b.write(c);
    }
    charge(b.size(), start);
    return utf8(b.toByteArray(), n); // marks a clipped name or pattern like any other clipped string
  }

  /** IEEE 754-2008 decimal128 (binary integer decimal) to the string form of the BSON Decimal128 spec. */
  static String decimal128(long hi, long lo) {
    boolean negative = hi < 0;
    int combination = (int) ((hi >>> 58) & 0x1f);
    if (combination == 0x1f) return "NaN";
    if (combination == 0x1e) return negative ? "-Infinity" : "Infinity";
    int exponent;
    BigInteger coefficient;
    if ((combination >>> 3) == 3) {
      exponent = (int) ((hi >>> 47) & 0x3fff);
      coefficient = BigInteger.ZERO; // the implied 0b100 prefix always exceeds 10^34 - 1, which the spec reads as zero
    } else {
      exponent = (int) ((hi >>> 49) & 0x3fff);
      coefficient = BigInteger.valueOf(hi & 0x1_FFFF_FFFF_FFFFL).shiftLeft(64).or(new BigInteger(Long.toUnsignedString(lo)));
      if (coefficient.compareTo(MAX_COEFFICIENT) > 0) coefficient = BigInteger.ZERO;
    }
    String s = new BigDecimal(coefficient, -(exponent - 6176)).toString();
    return negative ? "-" + s : s;
  }
}
