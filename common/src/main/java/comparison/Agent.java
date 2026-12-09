package comparison;

import java.util.List;

/**
 * The matchmaking agent, implemented once per framework. One instance holds what an application
 * shares across sessions (the model client); each {@link #run} drives one conversation to its end.
 */
public interface Agent extends AutoCloseable {

  /** The limits the agent runs under. */
  enum Setup {
    /** No fault is injected; generous timeouts. */
    SCRIPTED,
    /**
     * Faults are injected. Where the framework offers them: stream idle (or read) timeout 2 s, tool
     * timeout 5 s, and its default retry of an overloaded (529) answer.
     */
    FAULTS
  }

  /** Builds the agent of one framework. */
  interface Factory {
    Agent create(Setup setup, String scriptedUrl);

    /** The framework's short name, used in file names. */
    String version();
  }

  /**
   * Runs one session of {@code script} with {@code prompt}; never throws for a session failure. In
   * the {@code cancel} script the agent cancels the run as soon as it sees the first streamed text.
   */
  Outcome run(String script, String session, String prompt);

  @Override
  void close();

  /**
   * What one session ended as.
   *
   * @param terminal {@code Success}, {@code Cancelled}, or {@code Error:<type>}
   * @param parsed true when the framework's structured output returned a typed value
   * @param shortlist ids in the parsed shortlist
   * @param modelCalls model calls the session made, 0 if the framework does not report them
   * @param toolResults tool calls the session ran
   * @param detail the error or cancellation text of a non-success terminal
   */
  record Outcome(
      String terminal,
      boolean parsed,
      int shortlist,
      int modelCalls,
      int toolResults,
      String detail,
      List<String> shortlistIds) {
    public Outcome {
      shortlistIds = shortlistIds == null ? List.of() : List.copyOf(shortlistIds);
    }

    public Outcome(
        String terminal, boolean parsed, int shortlist, int modelCalls, int toolResults, String detail) {
      this(terminal, parsed, shortlist, modelCalls, toolResults, detail, List.of());
    }
  }
}
