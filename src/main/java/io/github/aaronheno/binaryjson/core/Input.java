package io.github.aaronheno.binaryjson.core;

import java.io.IOException;
import java.io.InputStream;

/** Sequential reader that tracks the byte offset. Never reads more than the caller keeps; skipped bytes are not buffered. */
public final class Input {
  private final InputStream in;
  private final long size;
  private long pos;

  public Input(InputStream in, long size) {
    this.in = in;
    this.size = size;
  }

  public long pos() {
    return pos;
  }

  public long remaining() {
    return size - pos;
  }

  public int u8() throws IOException {
    int b = in.read();
    if (b < 0) throw new DecodeException(pos, "unexpected end of data");
    pos++;
    return b;
  }

  public long be(int n) throws IOException {
    long v = 0;
    for (int i = 0; i < n; i++) v = (v << 8) | u8();
    return v;
  }

  public long le(int n) throws IOException {
    long v = 0;
    for (int i = 0; i < n; i++) v |= (long) u8() << (8 * i);
    return v;
  }

  /** Consumes n bytes (the caller has checked n against remaining()) and returns the first keep of them. */
  byte[] take(long n, int keep) throws IOException {
    int k = (int) Math.min(n, keep);
    byte[] b = in.readNBytes(k);
    if (b.length < k) throw new DecodeException(pos + b.length, "unexpected end of data");
    pos += k;
    for (long skip = n - k; skip > 0; ) {
      long s = in.skip(skip);
      if (s <= 0) {
        if (in.read() < 0) throw new DecodeException(pos, "unexpected end of data");
        s = 1;
      }
      skip -= s;
      pos += s;
    }
    return b;
  }
}
