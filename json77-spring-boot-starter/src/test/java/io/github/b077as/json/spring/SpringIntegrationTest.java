package io.github.b077as.json.spring;

import io.github.b077as.json.Json;
import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.annotation.JsonIgnore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real servers, real HTTP: what a client actually receives. */
class SpringIntegrationTest {

    /** A field Jackson would not know to skip proves that json77 produced the output. */
    public static final class User {
        String firstName;
        Instant createdAt;
        @JsonIgnore
        String passwordHash = "secret-hash";
    }

    record Item(String name, int quantity) {
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static HttpResponse<String> send(int port, String method, String path, String contentType,
                                             String body) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int port(ConfigurableApplicationContext context) {
        return context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    // ------------------------------------------------------------------ Spring MVC

    @RestController
    static class ServletController {

        @GetMapping("/user")
        User user() {
            User user = new User();
            user.firstName = "Ann";
            user.createdAt = Instant.parse("2026-12-12T10:00:00Z");
            return user;
        }

        @PostMapping("/items")
        List<Item> items(@RequestBody List<Item> items) {
            return items;
        }

        @PostMapping("/tree")
        JsonObject tree(@RequestBody JsonObject body) {
            return Json.obj("received", body, "ok", true);
        }

        @GetMapping("/quick")
        Object quick() {
            return Json.obj("status", "up", "n", 1);
        }

        @GetMapping("/map")
        Map<String, Object> map() {
            return Map.of("k", List.of(1));
        }

        @GetMapping("/problem")
        ProblemDetail problem() {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "taken");
            problem.setProperty("field", "name");
            return problem;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(ServletController.class)
    static class ServletApp {
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class Mvc {

        private ConfigurableApplicationContext context;
        private int port;

        @BeforeAll
        void start() {
            context = SpringApplication.run(ServletApp.class, "--server.port=0",
                    "--spring.main.web-application-type=servlet", "--json77.naming=SNAKE_CASE",
                    "--json77.limits.max-depth=8", "--management.endpoints.web.exposure.include=health,info");
            port = port(context);
        }

        @AfterAll
        void stop() {
            context.close();
        }

        @Test
        void writesResponses() throws Exception {
            HttpResponse<String> response = send(port, "GET", "/user", null, null);
            assertEquals(200, response.statusCode());
            assertEquals("{\"first_name\":\"Ann\",\"created_at\":\"2026-12-12T10:00:00Z\"}", response.body());
            assertTrue(response.headers().firstValue("content-type").orElseThrow().startsWith("application/json"));
            assertEquals("{\"status\":\"up\",\"n\":1}", send(port, "GET", "/quick", null, null).body());
            assertEquals("{\"k\":[1]}", send(port, "GET", "/map", null, null).body());
        }

        @Test
        void readsRequestsAndRejectsBadOnesWith400() throws Exception {
            String items = "[{\"name\":\"a\",\"quantity\":2}]";
            assertEquals(items, send(port, "POST", "/items", "application/json", items).body());
            assertEquals("{\"received\":{\"a\":[1]},\"ok\":true}",
                    send(port, "POST", "/tree", "application/json", "{\"a\":[1]}").body());
            for (String bad : List.of("[{\"name\":\"a\",\"name\":\"b\"}]", "[{\"quantity\":1.5}]", "[1", "{}",
                    "[[[[[[[[[[[[1]]]]]]]]]]]]", "[{\"name\":\"a\",\"quantity\":\"2\"}]", "")) {
                HttpResponse<String> response = send(port, "POST", "/items", "application/json", bad);
                assertEquals(400, response.statusCode(), bad + " -> " + response.body());
                assertFalse(response.body().contains("json77"), response.body());
            }
            assertEquals(400, send(port, "POST", "/items", "application/json;charset=ISO-8859-1", items).statusCode());
        }

        @Test
        void problemDetailsFollowRfc9457() throws Exception {
            HttpResponse<String> response = send(port, "GET", "/problem", null, null);
            assertEquals(409, response.statusCode());
            JsonObject body = Json.parse(response.body()).asObject();
            assertEquals("taken", body.getString("detail"));
            assertEquals(409, body.getInt("status"));
            assertEquals("name", body.getString("field"), "extensions are top-level members");
            assertFalse(body.has("properties"), response.body());
            assertFalse(body.has("instance") && body.get("instance").isNull(), response.body());
        }

        @Test
        void restClientUsesJson77() {
            RestClient client = context.getBean(RestClient.Builder.class)
                    .baseUrl("http://localhost:" + port).build();
            List<Item> echoed = List.of(client.post().uri("/items").contentType(MediaType.APPLICATION_JSON)
                    .body(List.of(new Item("x", 3))).retrieve().body(Item[].class));
            assertEquals(List.of(new Item("x", 3)), echoed);
            // Only json77 applies the configured snake_case to a client body.
            String sent = client.post().uri("/tree").body(Json.obj("when", Instant.EPOCH)).retrieve()
                    .body(String.class);
            assertTrue(sent.contains("1970-01-01T00:00:00Z"), sent);
        }

        @Test
        void actuatorKeepsItsOwnFormat() throws Exception {
            assertEquals("{\"status\":\"UP\"}",
                    send(port, "GET", "/actuator/health", null, null).body().replace("\"groups\":[\"liveness\",\"readiness\"],", ""));
            HttpResponse<String> index = send(port, "GET", "/actuator", null, null);
            assertEquals(200, index.statusCode());
            assertTrue(index.body().contains("\"_links\""), index.body());
            HttpResponse<String> info = send(port, "GET", "/actuator/info", null, null);
            assertEquals(200, info.statusCode(), info.body());
        }

        @Test
        void exposesTheMapperBean() {
            assertEquals("{\"first_name\":null,\"created_at\":null}",
                    context.getBean(Json77.class).write(new User()));
        }
    }

    // ------------------------------------------------------------------ WebFlux

    @RestController
    static class ReactiveController {

        @GetMapping("/mono")
        Mono<Item> mono() {
            return Mono.just(new Item("a", 1));
        }

        @GetMapping("/flux")
        Flux<Item> flux() {
            return Flux.just(new Item("a", 1), new Item("b", 2));
        }

        @GetMapping("/empty")
        Flux<Item> empty() {
            return Flux.empty();
        }

        @GetMapping(value = "/lines", produces = MediaType.APPLICATION_NDJSON_VALUE)
        Flux<Item> lines() {
            return flux();
        }

        @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        Flux<Item> events() {
            return flux();
        }

        @PostMapping("/one")
        Mono<Item> one(@RequestBody Mono<Item> item) {
            return item;
        }

        @PostMapping("/many")
        Mono<Integer> many(@RequestBody Flux<Item> items) {
            return items.map(Item::quantity).reduce(0, Integer::sum);
        }

        @PostMapping("/names")
        Mono<String> names(@RequestBody Flux<Item> items) {
            return items.map(Item::name).collectList().map(Json::write);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(ReactiveController.class)
    static class ReactiveApp {
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class WebFlux {

        private ConfigurableApplicationContext context;
        private int port;

        @BeforeAll
        void start() {
            context = SpringApplication.run(ReactiveApp.class, "--server.port=0",
                    "--spring.main.web-application-type=reactive", "--spring.http.codecs.max-in-memory-size=64KB",
                    "--json77.fail-on-unknown=true");
            port = port(context);
        }

        @AfterAll
        void stop() {
            context.close();
        }

        @Test
        void writesMonoFluxNdjsonAndEvents() throws Exception {
            assertEquals("{\"name\":\"a\",\"quantity\":1}", send(port, "GET", "/mono", null, null).body());
            String array = "[{\"name\":\"a\",\"quantity\":1},{\"name\":\"b\",\"quantity\":2}]";
            assertEquals(array, send(port, "GET", "/flux", null, null).body());
            assertEquals("[]", send(port, "GET", "/empty", null, null).body());
            assertEquals("{\"name\":\"a\",\"quantity\":1}\n{\"name\":\"b\",\"quantity\":2}\n",
                    send(port, "GET", "/lines", null, null).body());
            String events = send(port, "GET", "/events", null, null).body();
            assertTrue(events.replace("data: ", "data:").contains("data:{\"name\":\"b\",\"quantity\":2}"), events);
        }

        @Test
        void readsMonoAndStreams() throws Exception {
            String item = "{\"name\":\"é\",\"quantity\":1}";
            assertEquals(item, send(port, "POST", "/one", "application/json", item).body());
            assertEquals("6", send(port, "POST", "/many", "application/json",
                    "[{\"quantity\":1},{\"quantity\":2},{\"quantity\":3}]").body());
            assertEquals("3", send(port, "POST", "/many", "application/x-ndjson",
                    "{\"quantity\":1}\n{\"quantity\":2}\n").body());
            // Large enough to arrive in several network buffers, with multi-byte characters.
            String big = "[" + "{\"name\":\"é€😀\",\"quantity\":1},".repeat(20_000) + "{\"name\":\"end\",\"quantity\":0}]";
            assertEquals("20000", send(port, "POST", "/many", "application/json", big).body());
            HttpResponse<String> response = send(port, "POST", "/names", "application/json", big);
            assertEquals(200, response.statusCode());
            String names = response.body();
            assertEquals(20_001, Json.parse(names).asArray().size());
            assertFalse(names.contains("�"), "a character was split across buffers");
        }

        @Test
        void rejectsBadInput() throws Exception {
            for (String bad : List.of("{\"name\":\"a\",\"name\":\"b\"}", "{\"other\":1}", "{", "[1]")) {
                assertEquals(400, send(port, "POST", "/one", "application/json", bad).statusCode(), bad);
            }
            for (String bad : List.of("[{\"quantity\":1},]", "[{\"quantity\":1}", "[{\"x\":1}]")) {
                assertEquals(400, send(port, "POST", "/many", "application/json", bad).statusCode(), bad);
            }
            String oversized = "{\"name\":\"" + "a".repeat(100_000) + "\",\"quantity\":1}";
            int status = send(port, "POST", "/one", "application/json", oversized).statusCode();
            assertTrue(status == 413 || status == 400 || status == 500, "status " + status);
            assertEquals(413, status, "the in-memory limit is reported as payload too large");
        }

        @Test
        void actuatorKeepsItsOwnFormat() throws Exception {
            assertEquals("{\"status\":\"UP\"}",
                    send(port, "GET", "/actuator/health", null, null).body().replace("\"groups\":[\"liveness\",\"readiness\"],", ""));
            assertTrue(send(port, "GET", "/actuator", null, null).body().contains("\"_links\""));
        }

        @Test
        void webClientUsesJson77() {
            WebClient client = context.getBean(WebClient.Builder.class).baseUrl("http://localhost:" + port).build();
            Item item = client.post().uri("/one").bodyValue(new Item("w", 7)).retrieve()
                    .bodyToMono(Item.class).block(Duration.ofSeconds(20));
            assertEquals(new Item("w", 7), item);
            List<Item> items = client.get().uri("/flux").retrieve().bodyToFlux(Item.class).collectList()
                    .block(Duration.ofSeconds(20));
            assertInstanceOf(Item.class, items.get(0));
            assertEquals(2, items.size());
        }
    }
}
