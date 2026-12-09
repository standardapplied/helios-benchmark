package comparison.springai;

import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import org.reactivestreams.Subscription;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;

/** The matchmaking agent on Spring AI 2.1.0: a streaming {@link ChatClient} with tool calling. */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  static final String SYSTEM =
      "You are Light Grid's matchmaking agent. Use the tools to find and read candidates.";
  private static final String RUN = "run";
  private static final BeanOutputConverter<Recommendation> CONVERTER =
      new BeanOutputConverter<>(Recommendation.class);

  private final AnthropicChatModel model;
  private final ChatClient client;

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "springai";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    var options =
        AnthropicChatOptions.builder()
            .model("claude-sonnet-5-5")
            .maxTokens(4096)
            .apiKey("scripted")
            .baseUrl(scriptedUrl.replace("/v1/messages", ""));
    if (setup == Setup.FAULTS) {
      options.timeout(Duration.ofSeconds(2));
    }
    this.model = AnthropicChatModel.builder().options(options.build()).build();
    this.client =
        ChatClient.builder(model)
            .defaultSystem(SYSTEM)
            .defaultTools(new ProfileTools())
            .defaultAdvisors(new ModelCalls())
            .build();
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var run = new Run(script.equals(Scripts.CANCEL));
    try {
      client
          .prompt()
          .user(prompt + System.lineSeparator() + CONVERTER.getFormat())
          .advisors(advisors -> advisors.param(RUN, run))
          .toolContext(Map.of(RUN, run))
          .stream()
          .content()
          .subscribe(run);
    } catch (RuntimeException e) {
      return run.outcome("Error:" + e.getClass().getSimpleName(), null, e.toString());
    }
    return run.await();
  }

  @Override
  public void close() {
    model.getAnthropicClient().close();
    model.getAnthropicClientAsync().close();
  }

  /** One conversation: collects the streamed text of the latest model call and its counts. */
  private static final class Run extends BaseSubscriber<String> {
    private final boolean cancelOnText;
    private final CompletableFuture<Outcome> ended = new CompletableFuture<>();
    private final StringBuilder text = new StringBuilder();
    private int modelCalls;
    private int toolResults;

    Run(boolean cancelOnText) {
      this.cancelOnText = cancelOnText;
    }

    synchronized void modelCallStarted() {
      modelCalls++;
      text.setLength(0);
    }

    synchronized void toolRan() {
      toolResults++;
    }

    @Override
    protected void hookOnSubscribe(Subscription subscription) {
      subscription.request(Long.MAX_VALUE);
    }

    @Override
    protected synchronized void hookOnNext(String chunk) {
      text.append(chunk);
      if (cancelOnText && !chunk.isEmpty()) {
        cancel();
        ended.complete(outcome("Cancelled", null, "subscription cancelled on first text"));
      }
    }

    @Override
    protected synchronized void hookOnComplete() {
      try {
        ended.complete(outcome("Success", CONVERTER.convert(text.toString()), null));
      } catch (RuntimeException e) {
        ended.complete(outcome("Success", null, e.toString()));
      }
    }

    @Override
    protected void hookOnError(Throwable error) {
      ended.complete(outcome("Error:" + error.getClass().getSimpleName(), null, error.toString()));
    }

    Outcome await() {
      try {
        return ended.get();
      } catch (InterruptedException e) {
        cancel();
        Thread.currentThread().interrupt();
        return outcome("Error:Interrupted", null, e.toString());
      } catch (ExecutionException e) {
        throw new IllegalStateException(e.getCause());
      }
    }

    synchronized Outcome outcome(String terminal, Recommendation answer, String detail) {
      return new Outcome(
          terminal,
          answer != null,
          answer == null ? 0 : answer.shortlist().size(),
          modelCalls,
          toolResults,
          detail,
          answer == null ? List.of() : answer.shortlist());
    }
  }

  /**
   * Runs inside the tool-calling loop, once per model call. A streamed run emits the text of every
   * model call with no boundary between them, so this is where the run learns a new call began.
   */
  private static final class ModelCalls implements StreamAdvisor {

    @Override
    public String getName() {
      return "model-calls";
    }

    @Override
    public int getOrder() {
      return ToolCallingAdvisor.DEFAULT_ORDER + 1;
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
      ((Run) request.context().get(RUN)).modelCallStarted();
      return chain.nextStream(request);
    }
  }

  /** The two tools, shared by every conversation; the run arrives in the tool context. */
  public static final class ProfileTools {

    @Tool(
        name = "search_profiles",
        description = "Search the profile pool; returns up to 20 matching profiles, one per line")
    public String searchProfiles(
        @ToolParam(description = "keywords: skills, roles, cities") String query, ToolContext context) {
      if (query.equals(Scripts.HANG_QUERY)) {
        try {
          new CountDownLatch(1).await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return "search interrupted";
        }
      }
      ran(context);
      return Profiles.search(query);
    }

    @Tool(name = "get_profile", description = "Read one profile by id, for example p012")
    public String getProfile(@ToolParam(description = "profile id") String id, ToolContext context) {
      ran(context);
      return Profiles.render(id);
    }

    private static void ran(ToolContext context) {
      ((Run) context.getContext().get(RUN)).toolRan();
    }
  }
}
