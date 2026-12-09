package comparison.langgraph4j;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.GraphStateException;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.agentexecutor.AgentExecutor;
import org.bsc.langgraph4j.streaming.StreamingOutput;

/** The matchmaking agent on LangGraph4j 1.9.11 (AgentExecutor over LangChain4j 1.24.1). */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  static final String SYSTEM =
      "You are Light Grid's matchmaking agent. Use the tools to find and read candidates.";
  static final int MAX_TURNS = 40;
  static final int STEPS_PER_TURN = 2;
  static final int START_AND_END_STEPS = 3;
  static final ObjectMapper JSON = new ObjectMapper();

  private final CompiledGraph<AgentExecutor.State> agent;
  private final RunnableConfig config =
      RunnableConfig.builder().recursionLimit(MAX_TURNS * STEPS_PER_TURN + START_AND_END_STEPS).build();

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "langgraph4j";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    var model =
        AnthropicStreamingChatModel.builder()
            .baseUrl(scriptedUrl.substring(0, scriptedUrl.length() - "messages".length()))
            .apiKey("scripted")
            .modelName("claude-sonnet-5-5")
            .maxTokens(4096)
            .timeout(Duration.ofSeconds(setup == Setup.FAULTS ? 2 : 60))
            .build();
    try {
      this.agent =
          AgentExecutor.builder()
              .chatModel(model)
              .systemMessage(SystemMessage.from(SYSTEM))
              .toolsFromObject(new ProfileTools())
              .build()
              .compile();
    } catch (GraphStateException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The two tools the agent calls. */
  public static final class ProfileTools {

    @Tool(
        name = "search_profiles",
        value = "Search the profile pool; returns up to 20 matching profiles, one per line")
    public String searchProfiles(
        @P(name = "query", value = "keywords: skills, roles, cities") String query)
        throws InterruptedException {
      if (query.equals(Scripts.HANG_QUERY)) {
        new CountDownLatch(1).await();
      }
      return Profiles.search(query);
    }

    @Tool(name = "get_profile", value = "Read one profile by id, for example p012")
    public String getProfile(@P(name = "id", value = "profile id") String id) {
      return Profiles.render(id);
    }
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var outputs = agent.stream(GraphInput.args(Map.of("messages", UserMessage.from(prompt))), config);
    AgentExecutor.State state = null;
    try {
      for (var output : outputs) {
        if (!(output instanceof StreamingOutput)) {
          state = output.state();
        } else if (script.equals(Scripts.CANCEL)) {
          outputs.cancel(true);
        }
      }
    } catch (RuntimeException e) {
      return outcome("Error:" + rootCause(e).getClass().getSimpleName(), null, state, rootCause(e).toString());
    }
    if (outputs.isCancelled()) {
      return outcome("Cancelled", null, state, "cancelled on first streamed text");
    }
    try {
      var answer = JSON.readValue(state.finalResponse().orElseThrow(), Recommendation.class);
      return outcome("Success", answer, state, null);
    } catch (JsonProcessingException | RuntimeException e) {
      return outcome("Error:" + e.getClass().getSimpleName(), null, state, e.toString());
    }
  }

  private static Outcome outcome(
      String terminal, Recommendation answer, AgentExecutor.State state, String detail) {
    var messages = state == null ? List.<Object>of() : List.<Object>copyOf(state.messages());
    return new Outcome(
        terminal,
        answer != null,
        answer == null ? 0 : answer.shortlist().size(),
        (int) messages.stream().filter(AiMessage.class::isInstance).count(),
        (int) messages.stream().filter(ToolExecutionResultMessage.class::isInstance).count(),
        detail,
        answer == null ? List.of() : answer.shortlist());
  }

  private static Throwable rootCause(Throwable e) {
    return e.getCause() == null ? e : rootCause(e.getCause());
  }

  @Override
  public void close() {}
}
