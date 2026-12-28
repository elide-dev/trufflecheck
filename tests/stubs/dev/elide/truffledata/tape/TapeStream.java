package dev.elide.truffledata.tape;

public abstract class TapeStream<M extends TapeOwner> implements AutoCloseable {
  public final TapeValue next() {
    return new TapeValue();
  }

  @Override
  public void close() {}
}
