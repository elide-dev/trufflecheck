package dev.elide.truffledata.tape;

public abstract class TapeOwner {
  public final TapeValue root() {
    return new TapeValue();
  }

  public TapeSnapshot snapshot() {
    return new TapeSnapshot();
  }
}
