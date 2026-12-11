package io.github.aaronheno.binaryjson.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HexFormat;

final class TestBytes {
  private TestBytes() {}

  static byte[] hex(String s) {
    return HexFormat.of().parseHex(s.replace(" ", ""));
  }

  static byte[] concat(byte[]... parts) {
    int n = 0;
    for (byte[] p : parts) n += p.length;
    byte[] out = new byte[n];
    int at = 0;
    for (byte[] p : parts) {
      System.arraycopy(p, 0, out, at, p.length);
      at += p.length;
    }
    return out;
  }

  static byte[] fixtureBytes(String name) {
    try (InputStream in = TestBytes.class.getResourceAsStream("/fixtures/" + name)) {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static Decoder.Result fixture(Format f, String name) {
    return Decoder.decode(f, fixtureBytes(name));
  }

  static Node get(Node map, String key) {
    for (Node c : map.children) if (key.equals(c.key)) return c;
    throw new AssertionError("no key " + key + " in " + map);
  }
}
