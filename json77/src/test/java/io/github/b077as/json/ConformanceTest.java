package io.github.b077as.json;

import io.github.b077as.json.query.JsonPath;
import io.github.b077as.json.schema.JsonSchema;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Third-party conformance suites, vendored under src/test/resources/conformance. */
class ConformanceTest {

    private static Path resource(String name) throws URISyntaxException {
        return Path.of(ConformanceTest.class.getResource("/conformance/" + name).toURI());
    }

    private static List<Path> jsonFiles(String directory) throws IOException, URISyntaxException {
        try (Stream<Path> files = Files.list(resource(directory))) {
            return files.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    /** JSONTestSuite: y_ must be accepted, n_ rejected, i_ is left to the implementation. */
    @TestFactory
    Stream<DynamicTest> jsonTestSuite() throws Exception {
        // RFC 8259 allows duplicate names ("SHOULD be unique"); json77 rejects them unless asked.
        Json77 lenientAboutDuplicates = Json77.builder().duplicateKeys(DuplicateKeys.LAST_WINS).build();
        return jsonFiles("jsontestsuite").stream().map(file -> {
            String name = file.getFileName().toString();
            return DynamicTest.dynamicTest(name, () -> {
                byte[] bytes = Files.readAllBytes(file);
                if (name.startsWith("y_object_duplicated")) {
                    assertThrows(JsonParseException.class, () -> Json.parse(bytes));
                    lenientAboutDuplicates.parse(bytes);
                } else if (name.startsWith("y_")) {
                    Json.parse(bytes);
                } else if (name.startsWith("n_")) {
                    assertThrows(JsonParseException.class, () -> Json.parse(bytes));
                } else {
                    try {
                        Json.parse(bytes);
                        System.out.println("i_ accepted " + name);
                    } catch (JsonParseException e) {
                        System.out.println("i_ rejected " + name);
                    }
                }
            });
        });
    }

    /** jsonpath-standard/jsonpath-compliance-test-suite (RFC 9535). */
    @Test
    void jsonPathComplianceSuite() throws Exception {
        JsonArray tests = Json.parse(Files.readAllBytes(resource("jsonpath/cts.json"))).asObject().getArray("tests");
        List<String> failures = new ArrayList<>();
        for (JsonValue item : tests) {
            JsonObject test = item.asObject();
            String name = test.getString("name");
            try {
                if (test.getBoolean("invalid_selector", false)) {
                    try {
                        JsonPath.compile(test.getString("selector"));
                        failures.add(name + ": invalid selector was accepted");
                    } catch (JsonException expected) {
                        // rejected, as it should be
                    }
                    continue;
                }
                List<JsonPath.Match> matches = JsonPath.compile(test.getString("selector")).matches(test.get("document"));
                JsonArray values = new JsonArray();
                JsonArray paths = new JsonArray();
                matches.forEach(m -> {
                    values.add(m.value());
                    paths.add(m.path());
                });
                boolean ok = test.has("result")
                        ? values.equals(test.get("result")) && paths.equals(test.get("result_paths"))
                        : test.getArray("results").asList().contains(values)
                                && test.getArray("results_paths").asList().contains(paths);
                if (!ok) {
                    failures.add(name + ": got " + values + " " + paths);
                }
            } catch (RuntimeException e) {
                failures.add(name + ": " + e);
            }
        }
        System.out.println("JSONPath compliance: " + (tests.size() - failures.size()) + "/" + tests.size());
        assertTrue(failures.isEmpty(), () -> failures.size() + " failures:\n" + String.join("\n", failures));
    }

    /** The same suite for the older drafts, with olderDrafts(): no accepted schema may be wrong. */
    @Test
    void jsonSchemaSuiteOlderDrafts() throws Exception {
        for (int draft : new int[] {4, 6, 7}) {
            int passed = 0;
            int refused = 0;
            List<String> failures = new ArrayList<>();
            for (Path file : jsonFiles("jsonschema")) {
                String fileName = file.getFileName().toString();
                for (JsonValue item : Json.parse(Files.readAllBytes(file)).asObject().getArray("tests")) {
                    JsonObject group = item.asObject();
                    if (!appliesTo(group.getString("compatibility", "3"), draft) || fileName.startsWith("format")) {
                        continue;
                    }
                    JsonSchema schema;
                    try {
                        schema = JsonSchema.builder().olderDrafts().build(group.get("schema"));
                    } catch (JsonException e) {
                        refused += group.getArray("tests").size();
                        continue;
                    }
                    for (JsonValue caseValue : group.getArray("tests")) {
                        JsonObject testCase = caseValue.asObject();
                        if (schema.isValid(testCase.get("data")) == testCase.getBoolean("valid")) {
                            passed++;
                        } else {
                            failures.add(fileName + " / " + group.getString("description") + " / "
                                    + testCase.getString("description"));
                        }
                    }
                }
            }
            System.out.println("JSON Schema draft " + draft + ": " + passed + " passed, " + failures.size()
                    + " failed, refused: " + refused);
            assertEquals(List.of(), failures, "draft " + draft);
        }
    }

    /** Whether a suite "compatibility" expression includes draft 2020-12. */
    private static boolean appliesTo2020(String compatibility) {
        return appliesTo(compatibility, 2020);
    }

    private static boolean appliesTo(String compatibility, int draft) {
        for (String constraint : compatibility.split(",")) {
            if (constraint.startsWith("<=")) {
                if (Integer.parseInt(constraint.substring(2)) < draft) {
                    return false;
                }
            } else if (constraint.startsWith("=")) {
                if (Integer.parseInt(constraint.substring(1)) != draft) {
                    return false;
                }
            } else if (Integer.parseInt(constraint) > draft) {
                return false;
            }
        }
        return true;
    }

    /**
     * JSON-Schema-Test-Suite, draft 2020-12 cases. Groups needing a feature json77 does not have
     * must be refused when compiled; no accepted schema may give a wrong verdict.
     */
    @Test
    void jsonSchemaSuite() throws Exception {
        int passed = 0;
        List<String> failures = new ArrayList<>();
        Map<String, Integer> refused = new TreeMap<>();
        for (Path file : jsonFiles("jsonschema")) {
            String fileName = file.getFileName().toString();
            JsonObject content = Json.parse(Files.readAllBytes(file)).asObject();
            for (JsonValue item : content.getArray("tests")) {
                JsonObject group = item.asObject();
                if (!appliesTo2020(group.getString("compatibility", "2020"))) {
                    continue;
                }
                boolean format = fileName.startsWith("format-");
                JsonSchema schema;
                try {
                    schema = JsonSchema.builder().build(group.get("schema"));
                } catch (JsonException e) {
                    refused.merge(fileName + ": " + e.getMessage() + (e.getMessage().startsWith("unresolved") ? " :: " + group.getString("description") + " :: " + group.get("schema") : ""), group.getArray("tests").size(), Integer::sum);
                    continue;
                }
                for (JsonValue caseValue : group.getArray("tests")) {
                    JsonObject testCase = caseValue.asObject();
                    String name = fileName + " / " + group.getString("description") + " / "
                            + testCase.getString("description");
                    try {
                        boolean valid = schema.isValid(testCase.get("data"));
                        // With format assertions off, format tests expect annotation behaviour.
                        if (valid == testCase.getBoolean("valid")) {
                            passed++;
                        } else if (!format) {
                            failures.add(name + ": expected valid=" + testCase.getBoolean("valid"));
                        }
                    } catch (RuntimeException e) {
                        failures.add(name + ": " + e);
                    }
                }
            }
        }
        System.out.println("JSON Schema 2020-12: " + passed + " passed, " + failures.size() + " failed, refused: "
                + refused.values().stream().mapToInt(Integer::intValue).sum());
        refused.forEach((reason, count) -> System.out.println("  refused " + count + "  " + reason));
        assertTrue(passed > 500, "suite did not run");
        assertEquals(List.of(), failures);
    }
}
