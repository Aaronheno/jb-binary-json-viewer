package io.github.aaronheno.binaryjson.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CancellationException;

/** Shared decoding loop, limits and value formatting. Subclasses read one top-level value per {@link #readTop} call. */
public abstract class Decoder {
  // shortcut: fixed caps on what is materialised (items, bytes kept per value and in total), make them settings if users hit them
  public static final int MAX_NODES = 200_000;
  public static final int MAX_DEPTH = 200;
  public static final int MAX_KEEP = 64 * 1024;
  public static final long MAX_TOTAL_KEEP = 32L << 20;

  /** Outcome of a decode. {@link #problem} is null when the whole input was decoded. */
  public record Result(Format format, long size, Node root, int topLevel, int nodes, long decodedTo,
                       String problem, long problemOffset, boolean limited) {}

  protected final Input in;
  /** Items materialised so far; map keys count only while they are decoded, since they end up as labels. */
  protected int nodes;
  private long kept;

  protected Decoder(Input in) {
    this.in = in;
  }

  public static Result decode(Format format, InputStream stream, long size) {
    Input in = new Input(stream, size);
    Decoder d = switch (format) {
      case MSGPACK -> new MsgPackDecoder(in);
      case CBOR -> new CborDecoder(in);
      case BSON -> new BsonDecoder(in);
    };
    return d.run(format, size);
  }

  public static Result decode(Format format, byte[] data) {
    return decode(format, new java.io.ByteArrayInputStream(data), data.length);
  }

  private Result run(Format format, long size) {
    Node seq = new Node(Node.Kind.ARRAY, null, -1, "sequence", 0);
    String problem = null;
    long at = -1;
    boolean limited = false;
    try {
      while (in.remaining() > 0) readTop(seq);
    } catch (DecodeException e) {
      problem = e.getMessage();
      at = e.offset;
      limited = e.limit;
    } catch (IOException e) {
      problem = "read failed: " + e.getMessage();
      at = in.pos();
    }
    seq.length = in.pos();
    Node root = seq;
    if (seq.children.size() == 1) {
      root = seq.children.get(0);
      root.index = -1;
    }
    return new Result(format, size, root, seq.children.size(), nodes, in.pos(), problem, at, limited);
  }

  protected abstract void readTop(Node seq) throws IOException;

  protected Node add(Node parent, Node.Kind kind, String key, int index, String type, long offset) throws DecodeException {
    if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    if (++nodes > MAX_NODES) {
      nodes--;
      throw new DecodeException(offset, "item limit reached (" + MAX_NODES + " items)", true);
    }
    Node n = new Node(kind, key, index, type, offset);
    parent.children.add(n);
    return n;
  }

  protected Node scalar(Node parent, String key, int index, String type, long offset, String text, String json) throws DecodeException {
    Node n = add(parent, Node.Kind.SCALAR, key, index, type, offset);
    n.text = text;
    n.json = json;
    n.length = in.pos() - offset;
    return n;
  }

  protected Node number(Node parent, String key, int index, String type, long offset, String digits) throws DecodeException {
    return scalar(parent, key, index, type, offset, digits, digits);
  }

  protected void depth(int depth, long offset) throws DecodeException {
    if (depth >= MAX_DEPTH) throw new DecodeException(offset, "nesting deeper than " + MAX_DEPTH + " levels");
  }

  /** Reads a length-prefixed payload of n bytes, keeping at most MAX_KEEP; rejects lengths beyond the data without allocating. */
  protected byte[] take(long n, long itemOffset) throws IOException {
    return take(n, itemOffset, MAX_KEEP);
  }

  protected byte[] take(long n, long itemOffset, int keep) throws IOException {
    if (n < 0 || n > in.remaining()) {
      throw new DecodeException(itemOffset, "declared length " + Long.toUnsignedString(n) + " runs past the end of the data ("
          + in.remaining() + " bytes left)");
    }
    byte[] b = in.take(n, Math.max(0, keep));
    charge(b.length, itemOffset);
    return b;
  }

  protected void charge(long bytes, long offset) throws DecodeException {
    kept += bytes;
    if (kept > MAX_TOTAL_KEEP) throw new DecodeException(offset, "value memory limit reached (" + (MAX_TOTAL_KEEP >> 20) + " MB)", true);
  }

  /** Map key as text: strings as they are, anything else as compact JSON. */
  protected static String label(Node key) {
    return key.kind == Node.Kind.SCALAR && key.json == null ? key.text : Json.compact(key, 200);
  }

  // ---- value formatting ----

  static final String CLIP = "…";

  static String utf8(byte[] b, long total) {
    return new String(b, StandardCharsets.UTF_8) + (total > b.length ? CLIP : "");
  }

  static String hex(byte[] b, long total) {
    int n = Math.min(b.length, 48);
    StringBuilder sb = new StringBuilder(n * 3 + 24);
    for (int i = 0; i < n; i++) {
      if (i > 0) sb.append(' ');
      sb.append(Character.forDigit((b[i] >> 4) & 15, 16)).append(Character.forDigit(b[i] & 15, 16));
    }
    if (total > n) sb.append(' ').append(CLIP).append(" (").append(total).append(" bytes)");
    return sb.toString();
  }

  static String binJson(byte[] b, long total, int subtype) {
    String s = "{\"$binary\": {\"base64\": \"" + Base64.getEncoder().encodeToString(b) + "\", \"subType\": \""
        + String.format("%02x", subtype) + "\"}";
    return s + (total > b.length ? ", \"$clippedFrom\": " + total + "}" : "}");
  }

  static String uuid(byte[] b) {
    StringBuilder sb = new StringBuilder(36);
    for (int i = 0; i < 16; i++) {
      if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-');
      sb.append(Character.forDigit((b[i] >> 4) & 15, 16)).append(Character.forDigit(b[i] & 15, 16));
    }
    return sb.toString();
  }

  static String dateJson(String iso) {
    return "{\"$date\": " + Json.quote(iso) + "}";
  }

  static String doubleJson(double d) {
    return Double.isFinite(d) ? Double.toString(d) : "{\"$numberDouble\": \"" + d + "\"}";
  }

  static String floatJson(float f) {
    return Float.isFinite(f) ? Float.toString(f) : "{\"$numberDouble\": \"" + f + "\"}";
  }
}
