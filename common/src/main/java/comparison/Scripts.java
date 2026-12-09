package comparison;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The shared workload description: what the scripted provider answers at each turn of each script.
 *
 * <p>Every scripted assistant turn carries a step marker {@code [[step <script> <session> <k>]]}
 * in its text, and the prompt carries step {@code -1}. The server answers turn {@code max(k) + 1}
 * of the script the markers name, so the answer is a function of the request alone: it survives
 * any history a framework resends.
 */
public final class Scripts {

  public static final String SHORT = "short";
  public static final String LONG = "long";
  public static final String STALL = "stall";
  public static final String OVERLOADED = "overloaded";
  public static final String CANCEL = "cancel";
  public static final String TOOL_TIMEOUT = "tooltimeout";
  public static final List<String> FAULTS = List.of(STALL, OVERLOADED, CANCEL, TOOL_TIMEOUT);

  public static final String VIEWER = "p007";
  public static final String HANG_QUERY = "__hang__";
  public static final List<String> EXPECTED_SHORTLIST = List.of("p012", "p101", "p230");

  private static final Pattern MARKER = Pattern.compile("\\[\\[step (\\w+) (\\w+) (-?\\d+)\\]\\]");

  private Scripts() {}

  /** One tool call a scripted turn makes. */
  public record Call(String name, String argsJson) {}

  /** One scripted assistant turn: its text and its tool calls (none for a final answer). */
  public record Turn(String text, List<Call> calls) {}

  /** Where a request stands: the script, the session, and the turn to answer. */
  public record Position(String script, String session, int next) {}

  /** The first user message of a session. */
  public static String prompt(String script, String session) {
    return "Find the best matches for viewer "
        + VIEWER
        + ". Search and read profiles, then"
        + " answer with JSON {\"shortlist\": [ids], \"reasons\": [strings]}. "
        + marker(script, session, -1);
  }

  /** The step marker for turn {@code k}. */
  public static String marker(String script, String session, int k) {
    return "[[step " + script + " " + session + " " + k + "]]";
  }

  /** The position a request body is at, or null when it holds no marker. */
  public static Position position(String body) {
    var m = MARKER.matcher(body);
    Position best = null;
    while (m.find()) {
      var k = Integer.parseInt(m.group(3));
      if (best == null || k + 1 > best.next()) {
        best = new Position(m.group(1), m.group(2), k + 1);
      }
    }
    return best;
  }

  /** Turn {@code k} of {@code script} for {@code session}; past the end, the last turn again. */
  public static Turn turn(String script, String session, int k) {
    var turns = turns(script, session);
    return turns.get(Math.min(k, turns.size() - 1));
  }

  /** Every turn of {@code script}. */
  public static List<Turn> turns(String script, String session) {
    return switch (script) {
      case SHORT -> shortTurns(session);
      case LONG -> longTurns(session);
      case STALL, CANCEL -> List.of(new Turn("Ranking candidates " + marker(script, session, 0), List.of()));
      case OVERLOADED -> List.of(finalTurn(script, session, 0, true));
      case TOOL_TIMEOUT ->
          List.of(
              tools(script, session, 0, search(HANG_QUERY)), finalTurn(script, session, 1, true));
      default -> throw new IllegalArgumentException("unknown script " + script);
    };
  }

  /** Number of tool calls {@code script} makes. */
  public static int toolCalls(String script) {
    return turns(script, "s0").stream().mapToInt(t -> t.calls().size()).sum();
  }

  /** Number of model calls {@code script} makes in a normal run. */
  public static int modelCalls(String script) {
    return turns(script, "s0").size();
  }

  private static List<Turn> shortTurns(String session) {
    return List.of(
        tools(SHORT, session, 0, search("climate Berlin")),
        tools(SHORT, session, 1, get("p012")),
        finalTurn(SHORT, session, 2, true));
  }

  private static List<Turn> longTurns(String session) {
    var calls = longCalls();
    var turns = new ArrayList<Turn>();
    var next = 0;
    for (var k = 0; k < 24; k++) {
      var width = k < 16 ? 2 : 1;
      turns.add(tools(LONG, session, k, calls.subList(next, next + width).toArray(Call[]::new)));
      next += width;
    }
    turns.add(finalTurn(LONG, session, 24, true));
    return List.copyOf(turns);
  }

  /** 40 calls: every fourth a search, the others profile reads. */
  private static List<Call> longCalls() {
    var searches =
        List.of(
            "climate Berlin", "fintech founder", "robotics mentor", "health Lagos", "design Seoul",
            "energy investor", "education Toronto", "ml engineer", "policy operator", "data Nairobi");
    var calls = new ArrayList<Call>();
    for (var i = 0; i < 40; i++) {
      calls.add(i % 4 == 3 ? search(searches.get(i / 4)) : get("p%03d".formatted(12 + 11 * i)));
    }
    return List.copyOf(calls);
  }

  private static Turn tools(String script, String session, int k, Call... calls) {
    return new Turn("Step " + k + ": gathering evidence. " + marker(script, session, k), List.of(calls));
  }

  private static Turn finalTurn(String script, String session, int k, boolean withShortlist) {
    var ids = withShortlist ? "\"p012\",\"p101\",\"p230\"" : "";
    return new Turn(
        "{\"shortlist\":["
            + ids
            + "],\"reasons\":[\"shared climate and fintech focus\",\"same city, complementary role\","
            + "\"strong Match.score\",\""
            + marker(script, session, k)
            + "\"]}",
        List.of());
  }

  private static Call search(String query) {
    return new Call("search_profiles", "{\"query\":" + Json.quote(query) + "}");
  }

  private static Call get(String id) {
    return new Call("get_profile", "{\"id\":" + Json.quote(id) + "}");
  }
}
