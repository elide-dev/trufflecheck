package dev.elide.truffledata.tape;

import com.oracle.truffle.api.interop.TruffleObject;
import java.util.Collections;
import java.util.Map;

public class TapeValue implements TruffleObject {
  public enum Kind {
    NULL,
    BOOLEAN,
    NUMBER,
    STRING,
    OBJECT,
    ARRAY
  }

  public Kind kind() {
    return Kind.STRING;
  }

  public String stringValue() {
    return "";
  }

  public long longValue() {
    return 0L;
  }

  public TapeValue member(String key) {
    return this;
  }

  public TapeValue element(long index) {
    return this;
  }

  public Iterable<TapeValue> elements() {
    return Collections.emptyList();
  }

  public Iterable<Map.Entry<TapeValue, TapeValue>> members() {
    return Collections.emptyList();
  }

  public TapeSnapshot snapshot() {
    return new TapeSnapshot();
  }
}
