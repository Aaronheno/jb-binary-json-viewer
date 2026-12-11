package io.github.aaronheno.binaryjson.core;

import static io.github.aaronheno.binaryjson.core.TestBytes.get;
import static io.github.aaronheno.binaryjson.core.TestBytes.hex;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class CborDecoderTest {
  private static Decoder.Result cbor(String hex) {
    return Decoder.decode(Format.CBOR, hex(hex));
  }

  private static String text(String hex) {
    Decoder.Result r = cbor(hex);
    assertNull(hex + ": " + r.problem(), r.problem());
    return r.root().text;
  }

  private static String json(String hex) {
    Decoder.Result r = cbor(hex);
    assertNull(hex + ": " + r.problem(), r.problem());
    return Json.compact(r.root(), 10_000);
  }

  private static void fails(String hex, String message) {
    Decoder.Result r = cbor(hex);
    assertTrue(hex + " -> " + r.problem(), r.problem() != null && r.problem().contains(message));
  }

  @Test
  public void decodesFixtureWrittenByCbor2() {
    Decoder.Result r = TestBytes.fixture(Format.CBOR, "sample.cbor");
    assertNull(r.problem());
    assertEquals(3, r.topLevel());
    Node selfDescribe = r.root().children.get(0);
    assertEquals("tag 55799 (self-describe CBOR)", selfDescribe.type);
    Node m = selfDescribe.children.get(0);
    assertEquals(19, m.children.size());
    assertEquals("h\u00e9llo", get(m, "text").text);
    assertEquals("1000000", get(m, "uint").text);
    assertEquals("-500", get(m, "neg").text);
    assertEquals("01 02 03", get(m, "bytes").text);
    assertEquals("float 16", get(m, "half").type);
    assertEquals("1.5", get(m, "half").text);
    assertEquals("1.1", get(m, "double").text);
    assertEquals("[1, [2, 3]]", Json.compact(get(m, "list"), 100));
    assertEquals("{\"$undefined\": true}", get(m, "undef").json);
    assertEquals("simple(99)", get(m, "simple").text);
    assertEquals("tag 0 (date/time)", get(m, "date").type);
    assertEquals("2024-01-02T03:04:05Z", get(m, "date").text);
    assertEquals("2023-11-14T22:13:20Z", get(m, "epoch").text);
    assertEquals("1208925819614629174706176", get(m, "bignum").text);
    assertEquals("-1208925819614629174706176", get(m, "negbig").text);
    assertEquals("https://example.com/a?b=c", get(m, "uri").text);
    assertEquals("12345678-1234-5678-1234-567812345678", get(m, "uuid").text);
    assertEquals("{\"$tag\": 1234, \"$value\": \"x\"}", Json.compact(get(m, "other"), 100));
    assertEquals("int key", get(m, "1").text);
    assertEquals("third", r.root().children.get(2).text);

    String json = Json.pretty(r.root(), 1 << 20);
    assertTrue(json, json.startsWith("[\n  {\n    \"1\": \"int key\","));
    assertTrue(json.contains("\"date\": {\"$date\": \"2024-01-02T03:04:05Z\"}"));
    assertTrue(json.contains("\"uuid\": {\"$uuid\": \"12345678-1234-5678-1234-567812345678\"}"));
  }

  /** Examples from RFC 8949 Appendix A. */
  @Test
  public void rfc8949AppendixA() {
    assertEquals("0", text("00"));
    assertEquals("23", text("17"));
    assertEquals("24", text("1818"));
    assertEquals("1000000000000", text("1b000000e8d4a51000"));
    assertEquals("18446744073709551615", text("1bffffffffffffffff"));
    assertEquals("-18446744073709551616", text("3bffffffffffffffff"));
    assertEquals("-1000", text("3903e7"));
    assertEquals("0.0", text("f90000"));
    assertEquals("-0.0", text("f98000"));
    assertEquals("65504.0", text("f97bff"));
    assertEquals("100000.0", text("fa47c35000"));
    assertEquals("5.9604645E-8", text("f90001"));
    assertEquals("-4.0", text("f9c400"));
    assertEquals("-4.1", text("fbc010666666666666"));
    assertEquals("Infinity", text("f97c00"));
    assertEquals("{\"$numberDouble\": \"NaN\"}", json("f97e00"));
    assertEquals("{\"$numberDouble\": \"-Infinity\"}", json("fbfff0000000000000"));
    assertEquals("false", json("f4"));
    assertEquals("null", json("f6"));
    assertEquals("simple(16)", text("f0"));
    assertEquals("simple(255)", text("f8ff"));
    assertEquals("2013-03-21T20:04:00Z", text("c074323031332d30332d32315432303a30343a30305a"));
    assertEquals("2013-03-21T20:04:00Z", text("c11a514b67b0"));
    assertEquals("2013-03-21T20:04:00.500Z", text("c1fb41d452d9ec200000"));
    assertEquals("{\"$tag\": 23, \"$value\": {\"$binary\": {\"base64\": \"AQIDBA==\", \"subType\": \"00\"}}}", json("d74401020304"));
    assertEquals("\"http://www.example.com\"", json("d82076687474703a2f2f7777772e6578616d706c652e636f6d"));
    assertEquals("18446744073709551616", text("c249010000000000000000"));
    assertEquals("-18446744073709551617", text("c349010000000000000000"));
    assertEquals("\"ü\"", json("62c3bc"));
    assertEquals("\"\u6c34\"", json("63e6b0b4"));
    assertEquals("[]", json("80"));
    assertEquals("[1, [2, 3], [4, 5]]", json("8301820203820405"));
    assertEquals("{\"1\": 2, \"3\": 4}", json("a201020304"));
    assertEquals("{\"a\": 1, \"b\": [2, 3]}", json("a26161016162820203"));
  }

  @Test
  public void indefiniteLengthItems() {
    Node b = cbor("5f42010243030405ff").root();
    assertEquals("bytes (indefinite)", b.type);
    assertEquals("01 02 03 04 05", b.text);
    assertEquals("streaming", text("7f657374726561646d696e67ff"));
    assertEquals("[1, [2, 3], [4, 5]]", json("9f018202039f0405ffff"));
    assertEquals("[1, [2, 3], [4, 5]]", json("83018202039f0405ff"));
    assertEquals("{\"a\": 1, \"b\": [2, 3]}", json("bf61610161629f0203ffff"));
    assertEquals("[\"a\", {\"b\": \"c\"}]", json("826161bf61626163ff"));
    assertEquals("array (indefinite)", cbor("9fff").root().type);
  }

  @Test
  public void sequenceOfTopLevelItems() {
    Decoder.Result r = cbor("01 6161 f5");
    assertEquals(3, r.topLevel());
    assertEquals("[1, \"a\", true]", Json.compact(r.root(), 100));
    assertEquals(3, r.root().children.get(2).offset);
  }

  @Test
  public void uuidTagNeedsSixteenBytes() {
    assertEquals("{\"$tag\": 37, \"$value\": {\"$binary\": {\"base64\": \"AQI=\", \"subType\": \"00\"}}}", json("d8254201 02"));
  }

  @Test
  public void malformedInputReportsOffset() {
    fails("ff", "unexpected break");
    fails("1c", "reserved additional information value 28");
    fails("fc", "reserved additional information value 28");
    fails("1f", "indefinite length is not allowed");
    fails("df00", "indefinite length is not allowed");
    fails("5f6161ff", "must be a definite-length byte string");
    fails("7f5f ff ff", "must be a definite-length text string");
    fails("f810", "simple value 16 must use the one-byte form");
    fails("a1 01 ff", "unexpected break");
    Decoder.Result r = cbor("83 01 02");
    assertEquals(3, r.problemOffset());
    assertEquals(2, r.root().children.size());
    Decoder.Result t = cbor("01 18");
    assertEquals(2, t.problemOffset());
    assertEquals("1", t.root().text);
  }

  @Test
  public void hostileLengthsDoNotAllocate() {
    fails("5b ffffffffffffffff", "runs past the end");
    fails("7a ffffffff 00", "declared length 4294967295 runs past the end");
    fails("9b 00000000ffffffff 00", "unexpected end of data");
    assertEquals(1, cbor("9b 00000000ffffffff 00").root().children.size());
    fails("9b ffffffffffffffff 00", "declares 18446744073709551615 items");
    fails("bb ffffffffffffffff 00", "declares 18446744073709551615 entries");
    fails("bb 00000000ffffffff 00 01", "unexpected end of data");
    fails("5f 5a ffffffff ff", "runs past the end");
  }

  @Test
  public void deepNestingIsCapped() {
    for (int lead : new int[] {0x81, 0x9f, 0xc1, 0xa1}) {
      byte[] b = new byte[3000];
      Arrays.fill(b, (byte) lead);
      if (lead == 0xa1) for (int i = 0; i < b.length; i += 2) b[i + 1] = 0x00; // {0: {0: ...}} has the value at every other byte
      Decoder.Result r = Decoder.decode(Format.CBOR, b);
      assertTrue(Integer.toHexString(lead) + " -> " + r.problem(), r.problem().contains("nesting deeper than"));
    }
  }
}
