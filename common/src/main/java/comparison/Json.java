package comparison;

import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Writes JSON from strings, numbers, booleans, lists and maps; enough for the app's own output. */
public final class Json {

  private Json() {}

  /** {@code value} as a JSON string literal. */
  public static String quote(String value) {
    var sb = new StringBuilder("\"");
    for (var c : value.toCharArray()) {
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        default -> {
          if (c < 0x20) {
            sb.append("\\u%04x".formatted((int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    return sb.append('"').toString();
  }

  /** A map as a JSON object, keys sorted. */
  public static String object(Map<String, ?> map) {
    return new TreeMap<>(map)
        .entrySet().stream()
            .map(e -> quote(e.getKey()) + ":" + value(e.getValue()))
            .collect(Collectors.joining(",", "{", "}"));
  }

  /** Any supported value as JSON. */
  public static String value(Object value) {
    return switch (value) {
      case null -> "null";
      case String s -> quote(s);
      case Double d when d.isNaN() || d.isInfinite() -> "null";
      case Number n -> n.toString();
      case Boolean b -> b.toString();
      case Map<?, ?> m -> object(castMap(m));
      case Collection<?> c -> c.stream().map(Json::value).collect(Collectors.joining(",", "[", "]"));
      case Record r -> quote(r.toString());
      default -> quote(value.toString());
    };
  }

  @SuppressWarnings("unchecked")
  private static Map<String, ?> castMap(Map<?, ?> m) {
    return (Map<String, ?>) m;
  }
}
