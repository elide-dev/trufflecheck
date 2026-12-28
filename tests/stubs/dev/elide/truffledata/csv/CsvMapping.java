package dev.elide.truffledata.csv;

import java.nio.file.Path;

public final class CsvMapping implements AutoCloseable {
  public static CsvMapping map(Path path) {
    return new CsvMapping();
  }

  @Override
  public void close() {}
}
