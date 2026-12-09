package comparison.embabel;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.LlmTool;
import com.embabel.agent.api.common.Asyncer;
import com.embabel.agent.api.common.OperationContext;
import com.embabel.agent.api.common.ToolStats;
import com.embabel.agent.api.event.AgentProcessEvent;
import com.embabel.agent.api.event.AgenticEventListener;
import com.embabel.agent.api.event.LlmInvocationEvent;
import com.embabel.agent.api.tool.config.ToolLoopConfiguration;
import com.embabel.agent.core.AgentPlatform;
import com.embabel.agent.core.ProcessOptions;
import com.embabel.agent.spi.loop.EmptyResponsePolicy;
import com.embabel.agent.spi.loop.ToolLoopFactory;
import com.embabel.agent.spi.loop.ToolNotFoundPolicy;
import com.embabel.common.ai.model.LlmOptions;
import comparison.Agent;
import comparison.Harness;
import comparison.Profiles;
import comparison.Scripts;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** The matchmaking agent on Embabel Agent 1.5.4. */
public final class MatchAgent implements Agent {

  /** The typed answer. */
  public record Recommendation(List<String> shortlist, List<String> reasons) {}

  /** What one run asks for. */
  public record MatchRequest(String prompt) {}

  static final String MODEL = "claude-sonnet-5-5";
  static final String SYSTEM =
      "You are Light Grid's matchmaking agent. Use the tools to find and read candidates.";

  private final ConfigurableApplicationContext context;
  private final AgentPlatform platform;
  private final com.embabel.agent.core.Agent matchmaker;

  public static void main(String[] args) throws Exception {
    Harness.run(
        new Factory() {
          @Override
          public Agent create(Setup setup, String scriptedUrl) {
            return new MatchAgent(setup, scriptedUrl);
          }

          @Override
          public String version() {
            return "embabel";
          }
        },
        args);
  }

  MatchAgent(Setup setup, String scriptedUrl) {
    var url = URI.create(scriptedUrl);
    var args =
        new ArrayList<>(
            List.of(
                "--embabel.agent.platform.models.anthropic.api-key=scripted",
                "--embabel.agent.platform.models.anthropic.base-url="
                    + url.getScheme()
                    + "://"
                    + url.getAuthority(),
                "--embabel.models.default-llm=" + MODEL,
                "--embabel.agent.platform.toolloop.max-iterations=40"));
    if (setup == Setup.FAULTS) {
      args.add("--embabel.agent.platform.toolloop.type=parallel");
      args.add("--embabel.agent.platform.toolloop.parallel.per-tool-timeout=5s");
      args.add("--benchmark.llm-timeout=2s");
    }
    this.context =
        new SpringApplicationBuilder(Application.class)
            .web(WebApplicationType.NONE)
            .run(args.toArray(String[]::new));
    this.platform = context.getBean(AgentPlatform.class);
    this.matchmaker =
        platform.agents().stream()
            .filter(agent -> agent.getName().equals(Matchmaker.class.getSimpleName()))
            .findFirst()
            .orElseThrow();
  }

  @Override
  public Outcome run(String script, String session, String prompt) {
    var options = new ProcessOptions();
    if (script.equals(Scripts.CANCEL)) {
      options = options.withListener(killOnFirstModelAnswer());
    }
    var process = platform.createAgentProcessFrom(matchmaker, options, new MatchRequest(prompt));
    Throwable failure = null;
    try {
      platform.start(process).get();
    } catch (InterruptedException e) {
      platform.killAgentProcess(process.getId());
      Thread.currentThread().interrupt();
      failure = e;
    } catch (ExecutionException e) {
      failure = e.getCause();
    }
    var modelCalls = process.getLlmInvocations().size();
    var toolStats = process.getToolsStats().getToolsStats().values();
    var toolResults = toolStats.stream().mapToInt(ToolStats::getCalls).sum();
    var detail = String.valueOf(failure == null ? process.getFailureInfo() : failure);
    return switch (process.getStatus()) {
      case COMPLETED -> {
        var answer = process.resultOfType(Recommendation.class);
        var size = answer.shortlist().size();
        yield new Outcome("Success", true, size, modelCalls, toolResults, null, answer.shortlist());
      }
      case KILLED -> new Outcome("Cancelled", false, 0, modelCalls, toolResults, detail);
      default -> {
        var type =
            failure == null ? process.getStatus().name() : failure.getClass().getSimpleName();
        yield new Outcome("Error:" + type, false, 0, modelCalls, toolResults, detail);
      }
    };
  }

  /**
   * Embabel's blocking tool loop streams no text, so the first model answer is the earliest point
   * a run can be cancelled at.
   */
  private AgenticEventListener killOnFirstModelAnswer() {
    var killed = new AtomicBoolean();
    return new AgenticEventListener() {
      @Override
      public void onProcessEvent(AgentProcessEvent event) {
        if (event instanceof LlmInvocationEvent && killed.compareAndSet(false, true)) {
          platform.killAgentProcess(event.getProcessId());
        }
      }
    };
  }

  @Override
  public void close() {
    context.close();
  }

  /** The Spring Boot application Embabel's auto-configuration runs in. */
  @SpringBootApplication
  static class Application {

    /**
     * Embabel 1.5.4 binds {@code embabel.agent.platform.toolloop.max-iterations} but never reads
     * it: every prompt-runner call is capped at 20 model turns. This applies the documented
     * property so the 25-turn script can run.
     */
    @Bean
    @Primary
    ToolLoopFactory toolLoopFactoryHonouringMaxIterations(
        ToolLoopConfiguration config,
        Asyncer asyncer,
        ToolNotFoundPolicy toolNotFound,
        EmptyResponsePolicy emptyResponse) {
      var configured =
          ToolLoopFactory.Companion.create(config, asyncer, toolNotFound, emptyResponse);
      return (sender, mapper, injection, ignoredMax, decorator, loopInspectors, transformers,
              callInspectors, callContext, notFound, empty) ->
          configured.create(
              sender, mapper, injection, config.getMaxIterations(), decorator, loopInspectors,
              transformers, callInspectors, callContext, notFound, empty);
    }
  }

  /** The Embabel agent: one action that asks the model, with tools, for the typed answer. */
  @com.embabel.agent.api.annotation.Agent(
      description = "Finds the best matches for a viewer in the Light Grid profile pool")
  static class Matchmaker {

    private final Duration llmTimeout;

    Matchmaker(@Value("${benchmark.llm-timeout:#{null}}") Duration llmTimeout) {
      this.llmTimeout = llmTimeout;
    }

    @AchievesGoal(description = "The best matches for the viewer were recommended")
    @Action
    Recommendation recommend(MatchRequest request, OperationContext context) {
      var llm = LlmOptions.withModel(MODEL).withMaxTokens(4096);
      if (llmTimeout != null) {
        llm = llm.withTimeout(llmTimeout);
      }
      return context
          .ai()
          .withLlm(llm)
          .withSystemPrompt(SYSTEM)
          .withToolObject(new ProfileTools())
          .createObject(request.prompt(), Recommendation.class);
    }
  }

  /** The two tools the model calls. */
  static class ProfileTools {

    @LlmTool(
        name = "search_profiles",
        description = "Search the profile pool; returns up to 20 matching profiles, one per line")
    String searchProfiles(
        @LlmTool.Param(description = "keywords: skills, roles, cities") String query)
        throws InterruptedException {
      if (query.equals(Scripts.HANG_QUERY)) {
        new CountDownLatch(1).await();
      }
      return Profiles.search(query);
    }

    @LlmTool(name = "get_profile", description = "Read one profile by id, for example p012")
    String getProfile(@LlmTool.Param(description = "profile id") String id) {
      return Profiles.render(id);
    }
  }
}
