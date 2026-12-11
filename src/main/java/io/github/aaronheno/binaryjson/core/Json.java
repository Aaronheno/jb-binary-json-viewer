package io.github.aaronheno.binaryjson.core;

import java.util.List;

/** JSON rendering of a decoded tree, using extended-JSON objects for values plain JSON cannot hold. */
public final class Json {
  private Json() {}

  private static final class Cut extends RuntimeException {
    Cut() {
      super(null, null, false, false);
    }
  }

  /** Pretty-printed JSON; returns false when the text was cut at maxChars. */
  public static boolean write(Node n, StringBuilder sb, int maxChars) {
    try {
      write(n, sb, 0, maxChars);
      return true;
    } catch (Cut c) {
      return false;
    }
  }

  public static String pretty(Node n, int maxChars) {
    StringBuilder sb = new StringBuilder();
    if (!write(n, sb, maxChars)) sb.append("\n… (cut at ").append(maxChars).append(" characters)");
    return sb.toString();
  }

  public static String compact(Node n, int maxChars) {
    StringBuilder sb = new StringBuilder();
    try {
      write(n, sb, -1, maxChars);
    } catch (Cut c) {
      sb.setLength(Math.min(sb.length(), maxChars));
      sb.append('…');
    }
    return sb.toString();
  }

  private static void write(Node n, StringBuilder sb, int indent, int max) {
    if (sb.length() > max) throw new Cut();
    switch (n.kind) {
      case SCALAR -> sb.append(n.json != null ? n.json : quote(n.text));
      case TAG -> {
        if (n.json != null) sb.append(n.json);
        else if (n.children.isEmpty()) sb.append("null");
        else if (n.tag == 55799) write(n.children.get(0), sb, indent, max);
        else {
          sb.append("{\"$tag\": ").append(Long.toUnsignedString(n.tag)).append(", \"$value\": ");
          write(n.children.get(0), sb, indent, max);
          sb.append('}');
        }
      }
      case ARRAY, MAP -> {
        boolean map = n.kind == Node.Kind.MAP;
        if (n.children.isEmpty()) {
          sb.append(map ? "{}" : "[]");
          return;
        }
        sb.append(map ? '{' : '[');
        int inner = indent < 0 ? -1 : indent + 1;
        for (int i = 0; i < n.children.size(); i++) {
          Node c = n.children.get(i);
          if (i > 0) sb.append(indent < 0 ? ", " : ",");
          newline(sb, inner);
          if (map) sb.append(quote(c.key == null ? "" : c.key)).append(": ");
          write(c, sb, inner, max);
        }
        newline(sb, indent);
        sb.append(map ? '}' : ']');
      }
    }
  }

  private static void newline(StringBuilder sb, int indent) {
    if (indent < 0) return;
    sb.append('\n');
    for (int i = 0; i < indent; i++) sb.append("  ");
  }

  public static String quote(String s) {
    StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        default -> {
          if (c < 0x20 || c == 0x2028 || c == 0x2029) sb.append(String.format("\\u%04x", (int) c));
          else sb.append(c);
        }
      }
    }
    return sb.append('"').toString();
  }

  /** JSONPath-style location of the last node in a root-first path. Tag wrappers add no step. */
  public static String path(List<Node> nodes) {
    StringBuilder sb = new StringBuilder("$");
    for (int i = 1; i < nodes.size(); i++) {
      Node n = nodes.get(i);
      if (nodes.get(i - 1).kind == Node.Kind.TAG) continue;
      if (n.index >= 0) sb.append('[').append(n.index).append(']');
      else if (n.key != null && n.key.matches("[A-Za-z_$][A-Za-z0-9_$]*")) sb.append('.').append(n.key);
      else sb.append('[').append(quote(n.key == null ? "" : n.key)).append(']');
    }
    return sb.toString();
  }
}
