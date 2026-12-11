package io.github.aaronheno.binaryjson.core;

import java.io.IOException;

/** Malformed input at {@link #offset}, or (when {@link #limit}) a materialisation limit was reached there. */
public final class DecodeException extends IOException {
  public final long offset;
  public final boolean limit;

  public DecodeException(long offset, String message) {
    this(offset, message, false);
  }

  public DecodeException(long offset, String message, boolean limit) {
    super(message);
    this.offset = offset;
    this.limit = limit;
  }
}
