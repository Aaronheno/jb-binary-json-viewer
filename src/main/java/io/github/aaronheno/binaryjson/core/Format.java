package io.github.aaronheno.binaryjson.core;

public enum Format {
  MSGPACK("MessagePack"), CBOR("CBOR"), BSON("BSON");

  public final String title;

  Format(String title) {
    this.title = title;
  }
}
