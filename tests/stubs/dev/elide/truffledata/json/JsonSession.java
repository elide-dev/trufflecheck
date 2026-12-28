package dev.elide.truffledata.json;

import dev.elide.truffledata.tape.TapeSession;

public final class JsonSession extends TapeSession<JsonMessage> {
  public static JsonSession open() {
    return new JsonSession();
  }

  @Override
  public JsonMessage decode(byte[] bytes) {
    return new JsonMessage();
  }

  public JsonStream stream() {
    return new JsonStream();
  }
}
