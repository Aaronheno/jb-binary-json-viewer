package io.github.aaronheno.binaryjson.core;

import static io.github.aaronheno.binaryjson.core.TestBytes.hex;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class JsonTest {
  @Test
  public void pathUsesDotsAndBracketsAndSkipsTagWrappers() {
    // {"a": [1(1)], "a b": true}
    Node root = Decoder.decode(Format.CBOR, hex("a2 6161 81 c101 63612062 f5")).root();
    Node a = root.children.get(0), tag = a.children.get(0), content = tag.children.get(0);
    assertEquals("$.a[0]", Json.path(List.of(root, a, tag)));
    assertEquals("$.a[0]", Json.path(List.of(root, a, tag, content)));
    assertEquals("$[\"a b\"]", Json.path(List.of(root, root.children.get(1))));
    assertEquals("{\"a\": [{\"$date\": \"1970-01-01T00:00:01Z\"}], \"a b\": true}", Json.compact(root, 1000));
  }

  @Test
  public void sequencePathsIndexTheTopLevel() {
    Node seq = Decoder.decode(Format.MSGPACK, hex("01 81 a1 78 02")).root();
    assertEquals("$[1].x", Json.path(List.of(seq, seq.children.get(1), seq.children.get(1).children.get(0))));
  }

  @Test
  public void quoteEscapesControlCharacters() {
    assertEquals("\"a\\\"b\\\\c\\n\\t\\u0001\\u2028\"", Json.quote("a\"b\\c\n\t\u0001 "));
  }

  @Test
  public void prettyTextIsCutAtTheLimit() {
    byte[] b = new byte[1 + 2 + 1000];
    b[0] = (byte) 0xdc;
    b[1] = 0x03;
    b[2] = (byte) 0xe8;
    Node root = Decoder.decode(Format.MSGPACK, b).root();
    StringBuilder sb = new StringBuilder();
    assertFalse(Json.write(root, sb, 100));
    assertTrue(sb.length() < 200);
    assertTrue(Json.pretty(root, 100).endsWith("(cut at 100 characters)"));
    assertTrue(Json.write(root, new StringBuilder(), 1 << 20));
  }
}
