package androidx.media3.extractor.ts;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Where the forgiving readers (copied from Sports) write their few report lines. StreamLink Next sets [sink] to its
 * log at start; unset, the lines are dropped. [once] writes a line only the first time its key is seen (until reset).
 */
public final class LenientLog {
  public interface Sink { void line(String text); }

  public static volatile Sink sink;
  private static final Set<String> seen = Collections.synchronizedSet(new HashSet<>());

  private LenientLog() {}

  public static void line(String text) {
    Sink s = sink;
    if (s != null) {
      try { s.line(text); } catch (Throwable ignored) {}
    }
  }

  public static void once(String key, String text) {
    if (seen.add(key)) line(text);
  }

  /** A new play: the once-only lines may be written again. */
  public static void reset() { seen.clear(); }
}
