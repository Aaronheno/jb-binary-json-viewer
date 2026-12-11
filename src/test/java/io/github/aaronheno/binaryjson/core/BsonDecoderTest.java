package io.github.aaronheno.binaryjson.core;

import static io.github.aaronheno.binaryjson.core.TestBytes.concat;
import static io.github.aaronheno.binaryjson.core.TestBytes.get;
import static io.github.aaronheno.binaryjson.core.TestBytes.hex;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class BsonDecoderTest {
  private static byte[] doc(byte[] elements) {
    int size = elements.length + 5;
    return concat(new byte[] {(byte) size, (byte) (size >> 8), (byte) (size >> 16), (byte) (size >>> 24)}, elements, new byte[] {0});
  }

  private static byte[] doc(String elementsHex) {
    return doc(hex(elementsHex));
  }

  private static Decoder.Result bson(byte[] b) {
    return Decoder.decode(Format.BSON, b);
  }

  private static void fails(byte[] b, String message) {
    Decoder.Result r = bson(b);
    assertTrue(r.problem(), r.problem() != null && r.problem().contains(message));
  }

  @Test
  public void decodesMongodumpStyleFixtureWrittenByPymongo() {
    Decoder.Result r = TestBytes.fixture(Format.BSON, "sample.bson");
    assertNull(r.problem());
    assertEquals(3, r.topLevel());
    Node d0 = r.root().children.get(0), d1 = r.root().children.get(1), d2 = r.root().children.get(2);
    assertEquals(0, d0.offset);
    assertEquals(d0.length, d1.offset);
    assertEquals(d0.length + d1.length, d2.offset);
    assertEquals(453, d0.length + d1.length + d2.length);

    assertEquals("ObjectId", get(d0, "_id").type);
    assertEquals("65a1b2c3d4e5f60718293a4b", get(d0, "_id").text);
    assertEquals("{\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}", get(d0, "_id").json);
    assertEquals(4, get(d0, "_id").offset);
    assertEquals("Ada", get(d0, "name").text);
    assertEquals("int32", get(d0, "n32").type);
    assertEquals("42", get(d0, "n32").text);
    assertEquals("int64", get(d0, "n64").type);
    assertEquals("1099511627776", get(d0, "n64").text);
    assertEquals("2.5", get(d0, "dbl").text);
    assertEquals("12345.6789", get(d0, "dec").text);
    assertEquals("{\"$numberDecimal\": \"12345.6789\"}", get(d0, "dec").json);
    assertEquals("2024-01-02T03:04:05.678Z", get(d0, "when").text);
    assertEquals("true", get(d0, "ok").json);
    assertEquals("null", get(d0, "none").json);
    Node arr = get(d0, "arr");
    assertEquals(Node.Kind.ARRAY, arr.kind);
    assertEquals("[1, \"two\", {\"three\": 3}]", Json.compact(arr, 100));
    assertEquals(2, arr.children.get(2).index);
    assertEquals("{\"a\": {\"b\": \"c\"}}", Json.compact(get(d0, "sub"), 100));
    assertEquals("binary (generic)", get(d0, "bin").type);
    assertEquals("00 01 02", get(d0, "bin").text);
    assertEquals("binary (UUID)", get(d0, "uuid").type);
    assertEquals("12345678-1234-5678-1234-567812345678", get(d0, "uuid").text);
    assertEquals("binary (MD5)", get(d0, "md5").type);
    assertEquals("/^ab+c$/i", get(d0, "re").text);
    assertEquals("{\"$timestamp\": {\"t\": 1700000000, \"i\": 7}}", get(d0, "ts").json);
    assertEquals("MinKey", get(d0, "min").text);
    assertEquals("MaxKey", get(d0, "max").text);
    assertEquals("{\"$code\": \"function(){return 1;}\"}", get(d0, "code").json);
    assertEquals("{\"$code\": \"function(){return x;}\", \"$scope\": {\"x\": 1}}", Json.compact(get(d0, "codews"), 200));
    assertEquals("JavaScript code with scope (deprecated)", get(d0, "codews").type);
    assertEquals("Grace", get(d1, "name").text);
    assertEquals("[]", Json.compact(get(d2, "tags"), 100));
  }

  @Test
  public void decimal128MatchesReferenceLibraryStrings() {
    Node d = TestBytes.fixture(Format.BSON, "decimals.bson").root();
    String[] expected = {"0", "-0", "1.5", "-12345.6789", "1E+3", "1.23E-10", "0.000001", "1E-7", "Infinity", "-Infinity",
        "NaN", "9.999999999999999999999999999999999E+6144", "1E-6176", "100"};
    for (int i = 0; i < expected.length; i++) assertEquals("d" + i, expected[i], get(d, "d" + i).text);
  }

  @Test
  public void decimal128NonCanonicalCoefficientIsZero() {
    // combination bits 11 with an exponent of 6176 (bias) means a coefficient above 10^34 - 1, which the spec reads as 0
    assertEquals("0", BsonDecoder.decimal128(0x6C10_0000_0000_0000L, 0));
  }

  @Test
  public void deprecatedTypesAreShownByName() {
    byte[] b = doc("06 61 00"
        + "0c 62 00 03000000 6e7300 0102030405060708090a0b0c"
        + "0e 63 00 02000000 7800");
    Node d = bson(b).root();
    assertEquals("undefined (deprecated)", get(d, "a").type);
    assertEquals("{\"$undefined\": true}", get(d, "a").json);
    assertEquals("DBPointer (deprecated)", get(d, "b").type);
    assertEquals("{\"$dbPointer\": {\"$ref\": \"ns\", \"$id\": {\"$oid\": \"0102030405060708090a0b0c\"}}}", get(d, "b").json);
    assertEquals("symbol (deprecated)", get(d, "c").type);
    assertEquals("x", get(d, "c").text);
  }

  @Test
  public void binarySubtypes() {
    Node d = bson(doc("05 61 00 10000000 03 00112233445566778899aabbccddeeff"
        + "05 62 00 01000000 80 ff"
        + "05 63 00 02000000 09 0300")).root();
    assertEquals("binary (UUID, legacy)", get(d, "a").type);
    assertEquals("00112233-4455-6677-8899-aabbccddeeff (stored byte order)", get(d, "a").text);
    assertEquals("binary (user-defined 0x80)", get(d, "b").type);
    assertEquals("{\"$binary\": {\"base64\": \"/w==\", \"subType\": \"80\"}}", get(d, "b").json);
    assertEquals("binary (vector)", get(d, "c").type);
  }

  @Test
  public void malformedDocumentsReportOffset() {
    fails(hex("ffffffff"), "below the 5-byte minimum");
    fails(hex("00000010 00"), "declares 268435456 bytes but ends after 5");
    fails(doc("20 61 00"), "unknown element type 0x20");
    fails(doc("02 61 00 ffffffff"), "string length -1 is below the minimum");
    fails(doc("02 61 00 ffffff7f 00"), "runs past the end of its document");
    fails(doc("02 61 00 02000000 7878"), "not terminated by a zero byte");
    fails(doc("08 61 00 02"), "boolean byte is 2");
    fails(hex("07000000 10 61 62"), "name has no terminating zero byte");
    fails(doc("05 61 00 ffffff7f 00"), "binary length");
    fails(hex("0a000000 10 61 00 01000000 00"), "no terminating zero byte inside its declared size");
    fails(concat(doc(""), hex("0e000000")), "declares 14 bytes but only 4 are available");
    fails(doc(concat(hex("03 61 00"), hex("40000000 00"))), "declares 64 bytes but ends after 5");
  }

  @Test
  public void truncatedDocumentKeepsDecodedElements() {
    byte[] full = doc("10 61 00 01000000 10 62 00 02000000");
    Decoder.Result r = bson(Arrays.copyOf(full, full.length - 6));
    assertEquals(12, r.problemOffset());
    assertEquals("{\"a\": 1}", Json.compact(r.root(), 100));
    assertEquals(-1, r.root().length);
  }

  @Test
  public void truncatedSecondDocumentKeepsTheFirst() {
    byte[] one = doc("10 61 00 01000000");
    Decoder.Result r = bson(concat(one, Arrays.copyOf(one, 7)));
    assertTrue(r.problem().contains("unexpected end of data"));
    assertEquals(19, r.problemOffset());
    assertEquals(2, r.topLevel());
    assertEquals("[{\"a\": 1}, {}]", Json.compact(r.root(), 100));
    assertEquals(12, r.root().children.get(0).length);
    assertEquals(-1, r.root().children.get(1).length);
  }

  @Test
  public void longNamesAndPatternsAreMarkedAsClipped() {
    byte[] longText = new byte[70_000];
    Arrays.fill(longText, (byte) 'k');
    Node d = bson(doc(concat(hex("0a"), longText, hex("00"), hex("0b 72 00"), longText, hex("00 00")))).root();
    String key = d.children.get(0).key;
    assertEquals(Decoder.MAX_KEEP + 1, key.length());
    assertTrue(key.endsWith(Decoder.CLIP));
    assertTrue(get(d, "r").text.endsWith(Decoder.CLIP + "/"));
  }

  @Test
  public void deepNestingIsCapped() {
    byte[] d = doc("");
    for (int i = 0; i < 300; i++) d = doc(concat(hex("03 61 00"), d));
    Decoder.Result r = bson(d);
    assertTrue(r.problem(), r.problem().contains("nesting deeper than"));
  }
}
