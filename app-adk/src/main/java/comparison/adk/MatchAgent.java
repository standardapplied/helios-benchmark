package comparison.adk;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.agents.LlmAgent;
import com.google.adk.agents.RunConfig;
import com.google.adk.agents.RunConfig.StreamingMode;
import com.google.adk.events.Event;
import com.google.adk.models.Claude;
import com.google.adk.runner.InMemoryRunner;
import com.google.adk.tools.Annotations.Schema;
import com.google.adk.tools.FunctionTool;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import io.reactivex.rxjava3.subscribers.DisposableSubscriber;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/** The matchmaking agent on Google ADK 1.16.0: an LlmAgent on Claude, run in SSE streaming mode. */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  static final String SYSTEM =
      "You are Light Grid's matchmaking agent. Use the tools to find and read candidates.";
  private static final String USER = "u";
  private static final int MAX_TURNS = 40;
  private static final ObjectMapper JSON = new ObjectMapper();

  /** The two tools. */
  public static final class ProfileTools {
    @Schema(
        name = "search_profiles",
        description = "Search the profile pool; returns up to 20 matching profiles, one per line")
    public static String searchProfiles(
        @Schema(name = "query", description = "keywords: skills, roles, cities") String query) {
      if (query.equals(Scripts.HANG_QUERY)) {
        try {
          new CountDownLatch(1).await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return "search interrupted";
        }
      }
      return Profiles.search(query);
    }

    @Schema(name = "get_profile", description = "Read one profile by id, for example p012")
    public static String getProfile(@Schema(name = "id", description = "profile id") String id) {
      return Profiles.render(id);
    }
  }

  private static final RunConfig RUN_CONFIG =
      RunConfig.builder()
          .streamingMode(StreamingMode.SSE)
          .maxLlmCalls(MAX_TURNS)
          .autoCreateSession(true)
          .build();

  private final InMemoryRunner runner;

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "adk";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    var client = AnthropicOkHttpClient.builder().baseUrl(scriptedUrl.replaceFirst("/v1/messages$", "")).apiKey("scripted");
    client.timeout(Duration.ofSeconds(setup == Setup.FAULTS ? 2 : 60));
    AnthropicClient anthropic = client.build();
    var model =
        Claude.builder().modelName("claude-sonnet-5-5").anthropicClient(anthropic).maxTokens(4096).build();
    var agent =
        LlmAgent.builder()
            .name("matchmaker")
            .model(model)
            .instruction(SYSTEM)
            .tools(
                FunctionTool.create(ProfileTools.class, "searchProfiles"),
                FunctionTool.create(ProfileTools.class, "getProfile"))
            .build();
    this.runner = new InMemoryRunner(agent, "comparison");
  }

  private static final class Run extends DisposableSubscriber<Event> {
    final CompletableFuture<Outcome> done = new CompletableFuture<>();
    final AtomicInteger modelCalls = new AtomicInteger();
    final AtomicInteger toolResults = new AtomicInteger();
    final boolean cancelOnText;
    String finalText;

    Run(boolean cancelOnText) {
      this.cancelOnText = cancelOnText;
    }

    @Override
    public void onNext(Event event) {
      if (!"matchmaker".equals(event.author())) {
        return;
      }
      toolResults.addAndGet(event.functionResponses().size());
      var partial = event.partial().orElse(false);
      if (partial) {
        if (cancelOnText && event.content().flatMap(Content::parts).stream().flatMap(List::stream)
            .anyMatch(p -> p.text().filter(t -> !t.isEmpty()).isPresent())) {
          dispose();
          done.complete(ended("Cancelled", "cancelled on first text"));
        }
        return;
      }
      if (event.functionResponses().isEmpty() && event.content().isPresent()) {
        modelCalls.incrementAndGet();
      }
      if (event.finalResponse()) {
        finalText =
            event.content().flatMap(Content::parts).stream()
                .flatMap(List::stream)
                .map(Part::text)
                .flatMap(java.util.Optional::stream)
                .reduce("", String::concat);
      }
    }

    @Override
    public void onError(Throwable error) {
      done.complete(ended("Error:" + error.getClass().getSimpleName(), error.toString()));
    }

    @Override
    public void onComplete() {
      try {
        var answer = JSON.readValue(finalText, Recommendation.class);
        done.complete(
            new Outcome(
                "Success",
                true,
                answer.shortlist().size(),
                modelCalls.get(),
                toolResults.get(),
                null,
                answer.shortlist()));
      } catch (Exception e) {
        done.complete(ended("Error:" + e.getClass().getSimpleName(), e.toString()));
      }
    }

    Outcome ended(String terminal, String detail) {
      return new Outcome(terminal, false, 0, modelCalls.get(), toolResults.get(), detail);
    }
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var run = new Run(script.equals(Scripts.CANCEL));
    runner.runAsync(USER, session, Content.fromParts(Part.fromText(prompt)), RUN_CONFIG).subscribe(run);
    try {
      return run.done.get();
    } catch (InterruptedException e) {
      run.dispose();
      Thread.currentThread().interrupt();
      return run.ended("Error:InterruptedException", e.toString());
    } catch (ExecutionException e) {
      return run.ended("Error:" + e.getCause().getClass().getSimpleName(), e.toString());
    } finally {
      run.dispose();
      runner.sessionService().deleteSession("comparison", USER, session).blockingAwait();
    }
  }

  @Override
  public void close() {
    runner.close().blockingAwait();
  }
}
