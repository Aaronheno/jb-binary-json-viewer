package io.github.aaronheno.binaryjson.core;

import static io.github.aaronheno.binaryjson.core.TestBytes.get;
import static io.github.aaronheno.binaryjson.core.TestBytes.hex;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class MsgPackDecoderTest {
  private static Decoder.Result mp(String hex) {
    return Decoder.decode(Format.MSGPACK, hex(hex));
  }

  private static int count(Node n) {
    int c = 1;
    if (n.children != null) for (Node k : n.children) c += count(k);
    return c;
  }

  @Test
  public void decodesFixtureWrittenByMsgpackPython() {
    Decoder.Result r = TestBytes.fixture(Format.MSGPACK, "sample.msgpack");
    assertNull(r.problem());
    assertEquals(3, r.topLevel());
    Node seq = r.root();
    assertEquals("sequence", seq.type);
    assertEquals(184, seq.length);

    Node m = seq.children.get(0);
    assertEquals("fixmap", m.type);
    assertEquals(15, m.children.size());
    assertEquals("Ada", get(m, "name").text);
    assertEquals("fixstr", get(m, "name").type);
    assertEquals("36", get(m, "age").text);
    assertEquals("-129", get(m, "neg").text);
    assertEquals("int 16", get(m, "neg").type);
    assertEquals("18446744073709551615", get(m, "big").text);
    assertEquals("uint 64", get(m, "big").type);
    assertEquals("3.14159", get(m, "pi").text);
    assertEquals("true", get(m, "ok").json);
    assertEquals("null", get(m, "nothing").json);
    assertEquals("00 01 fe ff", get(m, "raw").text);
    assertEquals("bin 8", get(m, "raw").type);
    assertEquals("{\"$binary\": {\"base64\": \"AAH+/w==\", \"subType\": \"00\"}}", get(m, "raw").json);
    Node tags = get(m, "tags");
    assertEquals(3, tags.children.size());
    assertEquals(2, tags.children.get(2).index);
    assertEquals("float 64", tags.children.get(2).type);
    assertEquals("2023-11-14T22:13:20.123456789Z", get(m, "when").text);
    assertEquals("timestamp (fixext 8, type -1)", get(m, "when").type);
    assertEquals("2023-11-14T22:13:20Z", get(m, "ts32").text);
    assertEquals("timestamp (fixext 4, type -1)", get(m, "ts32").type);
    assertEquals("1969-12-31T00:00:00.000000005Z", get(m, "ts96").text);
    assertEquals("timestamp (ext 8, type -1)", get(m, "ts96").type);
    assertEquals("ext 8, type 5", get(m, "ext").type);
    assertEquals("61 62 63", get(m, "ext").text);
    assertEquals("int key", get(m, "1").text);
    assertEquals("[[1, [2, [3]]]]", Json.compact(get(get(m, "nested"), "deep"), 1000));

    Node second = seq.children.get(1), third = seq.children.get(2);
    assertEquals(0xae, second.offset);
    assertEquals(4, second.length);
    assertEquals(0xb2, third.offset);
    assertEquals(6, third.length);
    assertEquals("third", third.text);

    assertEquals("map keys are labels, not items", count(seq) - 1, r.nodes());

    String json = Json.pretty(seq, 1 << 20);
    assertTrue(json.startsWith("[\n  {\n    \"name\": \"Ada\","));
    assertTrue(json.contains("\"when\": {\"$date\": \"2023-11-14T22:13:20.123456789Z\"}"));
    assertTrue(json.contains("\"1\": \"int key\""));
  }

  @Test
  public void decodesScalarWireFormats() {
    assertEquals("3.1415927", mp("ca 40 49 0f db").root().text);
    assertEquals("-1", mp("ff").root().text);
    assertEquals("-32", mp("e0").root().text);
    assertEquals("65535", mp("cd ff ff").root().text);
    assertEquals("-9223372036854775808", mp("d3 80 00 00 00 00 00 00 00").root().text);
    assertEquals("{\"$numberDouble\": \"NaN\"}", mp("cb 7f f8 00 00 00 00 00 00").root().json);
    assertEquals("", mp("a0").root().text);
    assertEquals("é", mp("d9 02 c3 a9").root().text);
  }

  @Test
  public void nonStringMapKeysBecomeLabels() {
    Node m = mp("82 92 01 02 a1 78 c0 01").root();
    assertEquals("[1, 2]", m.children.get(0).key);
    assertEquals("null", m.children.get(1).key);
  }

  @Test
  public void timestampWithUnexpectedLengthStaysRawExt() {
    Node n = mp("d5 ff 00 01").root();
    assertEquals("fixext 2, type -1", n.type);
    assertEquals("00 01", n.text);
  }

  @Test
  public void emptyInputIsAnEmptySequence() {
    Decoder.Result r = mp("");
    assertNull(r.problem());
    assertEquals(0, r.topLevel());
    assertEquals("[]", Json.compact(r.root(), 100));
  }

  @Test
  public void neverUsedByteStopsWithOffset() {
    Decoder.Result r = mp("01 c1 02");
    assertEquals(1, r.problemOffset());
    assertTrue(r.problem().contains("0xc1"));
    assertEquals("1", r.root().text);
  }

  @Test
  public void truncatedArrayKeepsDecodedItems() {
    Decoder.Result r = mp("93 01 02");
    assertTrue(r.problem().contains("unexpected end"));
    assertEquals(3, r.problemOffset());
    assertFalse(r.limited());
    assertEquals(2, r.root().children.size());
    assertEquals(-1, r.root().length);
  }

  @Test
  public void truncatedStringPayload() {
    Decoder.Result r = mp("a5 61 62");
    assertTrue(r.problem(), r.problem().contains("runs past the end"));
    assertEquals(0, r.problemOffset());
  }

  @Test
  public void hostileLengthsDoNotAllocate() {
    assertTrue(mp("db ff ff ff ff 41").problem().contains("4294967295"));
    assertTrue(mp("c6 ff ff ff ff 00").problem().contains("runs past the end"));
    assertTrue(mp("c9 ff ff ff ff 01 00").problem().contains("runs past the end"));
    Decoder.Result array = mp("dd ff ff ff ff 00");
    assertTrue(array.problem().contains("unexpected end"));
    assertEquals(6, array.problemOffset());
    assertEquals(1, array.root().children.size());
    Decoder.Result map = mp("df ff ff ff ff 00 00");
    assertTrue(map.problem().contains("unexpected end"));
    assertEquals(1, map.root().children.size());
  }

  @Test
  public void deepNestingIsCapped() {
    byte[] b = new byte[5000];
    Arrays.fill(b, (byte) 0x91);
    Decoder.Result r = Decoder.decode(Format.MSGPACK, b);
    assertTrue(r.problem().contains("nesting deeper than " + Decoder.MAX_DEPTH));
    assertEquals(Decoder.MAX_DEPTH, r.nodes());
    assertFalse(r.limited());
  }

  @Test
  public void itemLimitStopsWithPartialView() {
    int n = 250_000;
    byte[] b = new byte[5 + n];
    b[0] = (byte) 0xdd;
    b[1] = (byte) (n >>> 24);
    b[2] = (byte) (n >>> 16);
    b[3] = (byte) (n >>> 8);
    b[4] = (byte) n;
    Decoder.Result r = Decoder.decode(Format.MSGPACK, b);
    assertTrue(r.limited());
    assertEquals(Decoder.MAX_NODES, r.nodes());
    assertEquals(Decoder.MAX_NODES - 1, r.root().children.size());
    assertEquals(5 + Decoder.MAX_NODES - 1, r.problemOffset());
  }

  @Test
  public void longStringIsClippedButFullyConsumed() {
    int n = 100_000;
    byte[] b = new byte[5 + n + 1];
    b[0] = (byte) 0xdb;
    b[2] = (byte) (n >>> 16);
    b[3] = (byte) (n >>> 8);
    b[4] = (byte) n;
    Arrays.fill(b, 5, 5 + n, (byte) 'a');
    b[5 + n] = 0x07;
    Decoder.Result r = Decoder.decode(Format.MSGPACK, b);
    assertNull(r.problem());
    Node s = r.root().children.get(0);
    assertEquals(Decoder.MAX_KEEP + 1, s.text.length());
    assertTrue(s.text.endsWith("…"));
    assertEquals(5 + n, s.length);
    assertEquals("7", r.root().children.get(1).text);
  }
}
