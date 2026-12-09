package comparison.helios;

import com.standardapplied.helios.anthropic.AnthropicProvider;
import com.standardapplied.helios.anthropic.CachePolicy;
import com.standardapplied.helios.core.model.Model;
import com.standardapplied.helios.core.model.ModelConfig;
import com.standardapplied.helios.core.model.Reasoning;
import com.standardapplied.helios.core.schema.OutputSchema;
import com.standardapplied.helios.core.tool.ParameterType;
import com.standardapplied.helios.core.tool.Tool;
import com.standardapplied.helios.core.tool.ToolParameter;
import com.standardapplied.helios.core.tool.ToolResult;
import com.standardapplied.helios.session.AgentSession;
import com.standardapplied.helios.session.EventStream;
import com.standardapplied.helios.session.QueryEvent;
import com.standardapplied.helios.session.ResultMessage;
import com.standardapplied.helios.session.SessionLimits;
import com.standardapplied.helios.session.SessionOptions;
import com.standardapplied.helios.session.UserMessage;
import com.standardapplied.helios.session.tools.ToolBinding;
import com.standardapplied.helios.session.tools.ToolCategory;
import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** The matchmaking agent on Helios 3.2.2. */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  static final OutputSchema<Recommendation> SCHEMA = OutputSchema.of(Recommendation.class);
  static final String SYSTEM =
      "You are Light Grid's matchmaking agent. Use the tools to find and read candidates.";

  private final Setup setup;
  private final Model model;

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "helios";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    this.setup = setup;
    var config =
        ModelConfig.newBuilder()
            .withMaxOutputTokens(4096)
            .withReasoning(new Reasoning.Off())
            .withApiKey("scripted")
            .withBaseUrl(scriptedUrl);
    if (setup == Setup.FAULTS) {
      config.withStreamIdleTimeout(Duration.ofSeconds(2));
    }
    this.model =
        new AnthropicProvider().create("claude-sonnet-5-5", config.build(), CachePolicy.shortLived());
  }

  private SessionLimits limits() {
    var limits = SessionLimits.newBuilder().withMaxTurns(40).withMaxWallClock(Duration.ofMinutes(10));
    if (setup == Setup.FAULTS) {
      limits.withToolTimeoutDefault(Duration.ofSeconds(5));
    }
    return limits.build();
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var counts = new Counts();
    var options =
        SessionOptions.newBuilder()
            .withModel(model)
            .withSessionId(session)
            .withSystemPrompt(SYSTEM)
            .withTool(ToolBinding.newBuilder(searchTool()).withCategory(ToolCategory.READ).build())
            .withTool(ToolBinding.newBuilder(profileTool()).withCategory(ToolCategory.READ).build())
            .withOutputSchema(SCHEMA)
            .withLimits(limits())
            .build();
    try (var s = AgentSession.open(options)) {
      var events = s.events();
      var reader = Thread.ofVirtual().start(() -> read(s, events, script, counts));
      Recommendation answer = null;
      String detail = null;
      try {
        answer = s.runBlocking(UserMessage.text(prompt), SCHEMA);
      } catch (RuntimeException e) {
        detail = e.toString();
      }
      s.close();
      reader.join();
      var result = counts.result.getNow(null);
      var terminal =
          switch (result) {
            case null -> "Error:NoRunEnded";
            case ResultMessage.Success ok -> "Success";
            case ResultMessage.Cancelled c -> "Cancelled";
            default -> "Error:" + result.getClass().getSimpleName();
          };
      if (result != null && !(result instanceof ResultMessage.Success)) {
        detail = result.toString();
      }
      return new Outcome(
          terminal,
          answer != null,
          answer == null ? 0 : answer.shortlist().size(),
          counts.modelCalls.get(),
          counts.toolResults.get(),
          detail,
          answer == null ? List.of() : answer.shortlist());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static final class Counts {
    final CompletableFuture<ResultMessage> result = new CompletableFuture<>();
    final AtomicInteger toolResults = new AtomicInteger();
    final AtomicInteger modelCalls = new AtomicInteger();
    final AtomicBoolean cancelled = new AtomicBoolean();
  }

  private static void read(AgentSession s, EventStream events, String script, Counts counts) {
    for (var event : events) {
      switch (event) {
        case QueryEvent.ToolResult e -> counts.toolResults.incrementAndGet();
        case QueryEvent.ModelCallEnded e -> counts.modelCalls.incrementAndGet();
        case QueryEvent.AssistantText e -> {
          if (script.equals(Scripts.CANCEL) && counts.cancelled.compareAndSet(false, true)) {
            s.interrupt();
          }
        }
        case QueryEvent.RunEnded e -> counts.result.complete(e.result());
        default -> {}
      }
    }
  }

  static Tool searchTool() {
    return Tool.newBuilder()
        .withName("search_profiles")
        .withDescription("Search the profile pool; returns up to 20 matching profiles, one per line")
        .withParameter(
            ToolParameter.newBuilder()
                .withName("query")
                .withType(ParameterType.STRING)
                .withDescription("keywords: skills, roles, cities")
                .withRequired(true)
                .build())
        .withExecutor(
            (args, ctx) -> {
              var query = String.valueOf(args.get("query"));
              if (query.equals(Scripts.HANG_QUERY)) {
                try {
                  new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  return ToolResult.failure("search interrupted");
                }
              }
              return ToolResult.success(Profiles.search(query));
            })
        .build();
  }

  static Tool profileTool() {
    return Tool.newBuilder()
        .withName("get_profile")
        .withDescription("Read one profile by id, for example p012")
        .withParameter(
            ToolParameter.newBuilder()
                .withName("id")
                .withType(ParameterType.STRING)
                .withDescription("profile id")
                .withRequired(true)
                .build())
        .withExecutor((args, ctx) -> ToolResult.success(Profiles.render(String.valueOf(args.get("id")))))
        .build();
  }

  @Override
  public void close() {
    model.close();
  }
}
