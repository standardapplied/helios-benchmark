package comparison.langchain4j;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.TokenStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** The matchmaking agent on LangChain4j 1.24.1: a streaming AI Service with tools. */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  interface Matchmaker {
    @SystemMessage("You are Light Grid's matchmaking agent. Use the tools to find and read candidates.")
    TokenStream match(String prompt);
  }

  static final class ProfileTools {
    @Tool(
        name = "search_profiles",
        value = "Search the profile pool; returns up to 20 matching profiles, one per line")
    String searchProfiles(@P(name = "query", value = "keywords: skills, roles, cities") String query) {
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

    @Tool(name = "get_profile", value = "Read one profile by id, for example p012")
    String getProfile(@P(name = "id", value = "profile id") String id) {
      return Profiles.render(id);
    }
  }

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final int MAX_TURNS = 40;

  private final Matchmaker matchmaker;

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "langchain4j";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    var model =
        AnthropicStreamingChatModel.builder()
            .baseUrl(scriptedUrl.replaceFirst("messages$", ""))
            .apiKey("scripted")
            .modelName("claude-sonnet-5-5")
            .maxTokens(4096);
    if (setup == Setup.FAULTS) {
      model.timeout(Duration.ofSeconds(2));
    }
    this.matchmaker =
        AiServices.builder(Matchmaker.class)
            .streamingChatModel(model.build())
            .tools(new ProfileTools())
            .maxToolCallingRoundTrips(MAX_TURNS)
            .build();
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var done = new CompletableFuture<Outcome>();
    var modelCalls = new AtomicInteger();
    var toolResults = new AtomicInteger();
    var stream = new AtomicReference<StreamingHandle>();
    try {
      matchmaker
          .match(prompt)
          .onPartialResponseWithContext(
              (partial, context) -> {
                stream.set(context.streamingHandle());
                if (script.equals(Scripts.CANCEL)) {
                  context.streamingHandle().cancel();
                  done.complete(ended("Cancelled", modelCalls, toolResults, "cancelled on first text"));
                }
              })
          .onIntermediateResponse(response -> modelCalls.incrementAndGet())
          .onToolExecuted(execution -> toolResults.incrementAndGet())
          .onCompleteResponse(
              response -> {
                modelCalls.incrementAndGet();
                done.complete(answered(response, modelCalls, toolResults));
              })
          .onError(error -> done.complete(failed(error, modelCalls, toolResults)))
          .start();
      return done.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      var handle = stream.get();
      if (handle != null) {
        handle.cancel();
      }
      return failed(e, modelCalls, toolResults);
    } catch (ExecutionException | RuntimeException e) {
      return failed(e, modelCalls, toolResults);
    }
  }

  private static Outcome answered(ChatResponse response, AtomicInteger modelCalls, AtomicInteger toolResults) {
    try {
      var answer = JSON.readValue(response.aiMessage().text(), Recommendation.class);
      return new Outcome(
          "Success",
          true,
          answer.shortlist().size(),
          modelCalls.get(),
          toolResults.get(),
          null,
          answer.shortlist());
    } catch (JsonProcessingException | RuntimeException e) {
      return failed(e, modelCalls, toolResults);
    }
  }

  private static Outcome failed(Throwable error, AtomicInteger modelCalls, AtomicInteger toolResults) {
    return ended("Error:" + error.getClass().getSimpleName(), modelCalls, toolResults, error.toString());
  }

  private static Outcome ended(String terminal, AtomicInteger modelCalls, AtomicInteger toolResults, String detail) {
    return new Outcome(terminal, false, 0, modelCalls.get(), toolResults.get(), detail);
  }

  @Override
  public void close() {}
}
