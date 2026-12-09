package comparison;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The scripted provider: a localhost server that answers the Anthropic Messages API from {@link
 * Scripts}, streaming each turn as the recorded SSE event sequence (message_start, content blocks
 * with text and input_json deltas, message_delta, message_stop). It adds no delay; only the stall
 * and cancel scripts hold a stream open, and the overloaded script answers its first request 529.
 *
 * <p>Run as its own JVM: {@code java -cp common.jar comparison.ScriptServer <port>}.
 */
public final class ScriptServer {

  private static final String SUMMARY_REQUEST = "You are a summariser";
  private static final Duration HOLD = Duration.ofSeconds(200);
  private static final int CHUNK = 48;

  private final Set<String> overloadedOnce = ConcurrentHashMap.newKeySet();
  private final AtomicLong requests = new AtomicLong();
  private final AtomicLong summaries = new AtomicLong();

  public static void main(String[] args) throws Exception {
    var port = Integer.parseInt(args[0]);
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 512);
    var script = new ScriptServer();
    server.createContext("/v1/messages", script::handle);
    server.createContext("/stats", script::stats);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.start();
    System.out.println("script server listening on " + port);
    new CountDownLatch(1).await();
  }

  private void stats(HttpExchange exchange) throws IOException {
    var body = Json.object(Map.of("requests", requests.get(), "summaries", summaries.get()));
    reply(exchange, 200, "application/json", body);
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      requests.incrementAndGet();
      var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      var streaming = body.contains("\"stream\":true") || body.contains("\"stream\" : true");
      var inputTokens = Math.max(1, body.length() / 4);
      var position = Scripts.position(body);
      if (position == null) {
        reply(exchange, 400, "application/json", error("invalid_request_error", "no step marker"));
        return;
      }
      if (body.contains(SUMMARY_REQUEST)) {
        summaries.incrementAndGet();
        var summary =
            "Summary: the agent searched, read profiles and ranked candidates for viewer "
                + Scripts.VIEWER
                + ". "
                + Scripts.marker(position.script(), position.session(), position.next() - 1);
        answer(exchange, streaming, new Scripts.Turn(summary, List.of()), inputTokens, false);
        return;
      }
      if (position.script().equals(Scripts.OVERLOADED) && overloadedOnce.add(position.session())) {
        reply(exchange, 529, "application/json", error("overloaded_error", "Overloaded"));
        return;
      }
      var turn = Scripts.turn(position.script(), position.session(), position.next());
      var hold = position.script().equals(Scripts.STALL) || position.script().equals(Scripts.CANCEL);
      answer(exchange, streaming, turn, inputTokens, hold);
    } catch (IOException clientGone) {
      // the client closed the stream: a cancel, an idle timeout, or the end of a held reply
    }
  }

  private static void answer(
      HttpExchange exchange, boolean streaming, Scripts.Turn turn, int inputTokens, boolean hold)
      throws IOException {
    if (!streaming) {
      if (hold) {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, 0);
        var out = exchange.getResponseBody();
        out.write("{\"id\":\"msg_scripted\",\"type\":\"message\"".getBytes(StandardCharsets.UTF_8));
        out.flush();
        holdOpen(out);
        return;
      }
      reply(exchange, 200, "application/json", message(turn, inputTokens));
      return;
    }
    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
    exchange.sendResponseHeaders(200, 0);
    var out = exchange.getResponseBody();
    for (var event : events(turn, inputTokens, hold)) {
      out.write(event.getBytes(StandardCharsets.UTF_8));
      out.flush();
    }
    if (hold) {
      holdOpen(out);
    }
  }

  private static void holdOpen(OutputStream out) throws IOException {
    try {
      new CountDownLatch(1).await(HOLD.toSeconds(), TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    out.write(": still here\n\n".getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  private static List<String> events(Scripts.Turn turn, int inputTokens, boolean hold) {
    var events = new ArrayList<String>();
    events.add(
        sse(
            "message_start",
            "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_scripted\",\"type\":\"message\","
                + "\"role\":\"assistant\",\"content\":[],\"model\":\"claude-sonnet-5-5\","
                + "\"stop_reason\":null,\"stop_sequence\":null,\"usage\":{\"input_tokens\":"
                + inputTokens
                + ",\"cache_creation_input_tokens\":0,\"cache_read_input_tokens\":0,"
                + "\"output_tokens\":1}}}"));
    events.add(
        sse(
            "content_block_start",
            "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}"));
    for (var piece : chunks(turn.text())) {
      events.add(
          sse(
              "content_block_delta",
              "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":"
                  + Json.quote(piece)
                  + "}}"));
    }
    if (hold) {
      return events;
    }
    events.add(sse("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}"));
    var index = 1;
    for (var call : turn.calls()) {
      var id = "toolu_" + index + "_" + Integer.toHexString(System.identityHashCode(call));
      events.add(
          sse(
              "content_block_start",
              "{\"type\":\"content_block_start\",\"index\":"
                  + index
                  + ",\"content_block\":{\"type\":\"tool_use\",\"id\":\""
                  + id
                  + "\",\"name\":"
                  + Json.quote(call.name())
                  + ",\"input\":{}}}"));
      for (var piece : chunks(call.argsJson())) {
        events.add(
            sse(
                "content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":"
                    + index
                    + ",\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":"
                    + Json.quote(piece)
                    + "}}"));
      }
      events.add(sse("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":" + index + "}"));
      index++;
    }
    var stop = turn.calls().isEmpty() ? "end_turn" : "tool_use";
    events.add(
        sse(
            "message_delta",
            "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\""
                + stop
                + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":"
                + outputTokens(turn)
                + "}}"));
    events.add(sse("message_stop", "{\"type\":\"message_stop\"}"));
    return events;
  }

  private static String message(Scripts.Turn turn, int inputTokens) {
    var content = new ArrayList<String>();
    content.add("{\"type\":\"text\",\"text\":" + Json.quote(turn.text()) + "}");
    var index = 1;
    for (var call : turn.calls()) {
      content.add(
          "{\"type\":\"tool_use\",\"id\":\"toolu_"
              + index++
              + "_"
              + Integer.toHexString(System.identityHashCode(call))
              + "\",\"name\":"
              + Json.quote(call.name())
              + ",\"input\":"
              + call.argsJson()
              + "}");
    }
    return "{\"id\":\"msg_scripted\",\"type\":\"message\",\"role\":\"assistant\",\"model\":"
        + "\"claude-sonnet-5-5\",\"content\":["
        + String.join(",", content)
        + "],\"stop_reason\":\""
        + (turn.calls().isEmpty() ? "end_turn" : "tool_use")
        + "\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":"
        + inputTokens
        + ",\"cache_creation_input_tokens\":0,\"cache_read_input_tokens\":0,\"output_tokens\":"
        + outputTokens(turn)
        + "}}";
  }

  private static int outputTokens(Scripts.Turn turn) {
    var chars = turn.text().length() + turn.calls().stream().mapToInt(c -> c.argsJson().length()).sum();
    return Math.max(1, chars / 4);
  }

  private static List<String> chunks(String text) {
    var pieces = new ArrayList<String>();
    for (var i = 0; i < text.length(); i += CHUNK) {
      pieces.add(text.substring(i, Math.min(text.length(), i + CHUNK)));
    }
    return pieces;
  }

  private static String sse(String event, String data) {
    return "event: " + event + "\ndata: " + data + "\n\n";
  }

  private static String error(String type, String message) {
    return "{\"type\":\"error\",\"error\":{\"type\":\"" + type + "\",\"message\":\"" + message + "\"}}";
  }

  private static void reply(HttpExchange exchange, int status, String type, String body)
      throws IOException {
    var bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", type);
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
  }
}
