package io.github.aaronheno.binaryjson;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.fileTypes.FileType;
import io.github.aaronheno.binaryjson.core.Format;
import javax.swing.Icon;

/** Binary file types; each instance is registered in plugin.xml with its extensions. */
public final class BinaryJsonFileType implements FileType {
  public static final BinaryJsonFileType MSGPACK = new BinaryJsonFileType(Format.MSGPACK, "msgpack", "MessagePack binary data");
  public static final BinaryJsonFileType CBOR = new BinaryJsonFileType(Format.CBOR, "cbor", "CBOR binary data (RFC 8949)");
  public static final BinaryJsonFileType BSON = new BinaryJsonFileType(Format.BSON, "bson", "BSON binary data (MongoDB)");

  public final Format format;
  private final String extension;
  private final String description;

  private BinaryJsonFileType(Format format, String extension, String description) {
    this.format = format;
    this.extension = extension;
    this.description = description;
  }

  @Override
  public String getName() {
    return format.title;
  }

  @Override
  public String getDescription() {
    return description;
  }

  @Override
  public String getDefaultExtension() {
    return extension;
  }

  @Override
  public Icon getIcon() {
    return AllIcons.FileTypes.Json;
  }

  @Override
  public boolean isBinary() {
    return true;
  }

  @Override
  public boolean isReadOnly() {
    return true;
  }
}
