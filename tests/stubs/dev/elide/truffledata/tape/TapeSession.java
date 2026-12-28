package dev.elide.truffledata.tape;

import java.util.function.Function;

public abstract class TapeSession<M extends TapeOwner> implements AutoCloseable {
  public final <R> R with(byte[] bytes, Function<TapeValue, R> reader) {
    return reader.apply(new TapeValue());
  }

  public abstract M decode(byte[] bytes);

  public final void validate(byte[] bytes) {}

  @Override
  public void close() {}
}
