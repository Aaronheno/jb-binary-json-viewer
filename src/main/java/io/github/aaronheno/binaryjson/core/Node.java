package io.github.aaronheno.binaryjson.core;

import java.util.ArrayList;
import java.util.List;

/** One decoded item. Containers are attached to their parent before their content is read, so a failed decode keeps everything up to the failure. */
public final class Node {
  public enum Kind { SCALAR, ARRAY, MAP, TAG }

  public final Kind kind;
  /** Map key as text (non-string keys are rendered as compact JSON); null for array items, tag content and the root. */
  public final String key;
  /** Position inside the parent array or top-level sequence, else -1. */
  public int index;
  /** Wire type as the format names it, e.g. "fixstr", "tag 1 (epoch date/time)", "ObjectId". */
  public final String type;
  /** Offset of the item's first byte (for BSON elements: the element type byte). */
  public final long offset;
  /** Bytes the item covers; -1 when decoding stopped inside it. */
  public long length = -1;
  /** Display value for scalars and decoded tags. */
  public String text;
  /** JSON for scalars and decoded tags; for a scalar, null means "the JSON string of text". */
  public String json;
  /** CBOR tag number for TAG nodes. */
  public long tag = -1;
  public final List<Node> children;

  public Node(Kind kind, String key, int index, String type, long offset) {
    this.kind = kind;
    this.key = key;
    this.index = index;
    this.type = type;
    this.offset = offset;
    this.children = kind == Kind.SCALAR ? null : new ArrayList<>();
  }

  /** Short value text for a tree row or Copy Value. */
  public String display() {
    return switch (kind) {
      case SCALAR -> text;
      case TAG -> text != null ? text : "";
      case MAP -> "{" + children.size() + (children.size() == 1 ? " entry}" : " entries}");
      case ARRAY -> "[" + children.size() + (children.size() == 1 ? " item]" : " items]");
    };
  }

  @Override
  public String toString() {
    return (index >= 0 ? "[" + index + "]" : key != null ? key : "") + " " + display();
  }
}
