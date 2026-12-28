package dev.elide.truffledata.csv;

import dev.elide.truffledata.tape.TapeOwner;
import dev.elide.truffledata.tape.TapeSession;
import java.nio.file.Path;

public final class CsvSession extends TapeSession<TapeOwner> {
  public static CsvSession open() {
    return new CsvSession();
  }

  @Override
  public TapeOwner decode(byte[] bytes) {
    return new TapeOwner() {};
  }

  public static CsvMapping map(Path path) {
    return CsvMapping.map(path);
  }
}
