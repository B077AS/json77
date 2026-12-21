package io.github.b077as.json.processor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeHintsTest {

    @TempDir
    Path out;

    private final List<String> warnings = new ArrayList<>();

    private static JavaFileObject source(String path, String code) {
        return new SimpleJavaFileObject(URI.create("string:///" + path), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignore) {
                return code;
            }
        };
    }

    private void compile(boolean asModule, String... namesAndCode) throws IOException {
        List<JavaFileObject> files = new ArrayList<>();
        for (int i = 0; i < namesAndCode.length; i += 2) {
            files.add(source(namesAndCode[i], namesAndCode[i + 1]));
        }
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            String path = System.getProperty("java.class.path");
            List<String> options = new ArrayList<>(List.of("-d", out.toString(), asModule ? "--module-path" : "-classpath", path));
            var task = compiler.getTask(null, manager, diagnostics, options, null, files);
            task.setProcessors(List.of(new JsonReflectProcessor()));
            assertTrue(task.call(), () -> diagnostics.getDiagnostics().toString());
        }
        diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.WARNING)
                .forEach(d -> warnings.add(d.getMessage(null)));
    }

    private List<String> names(String root) throws IOException {
        String json = Files.readString(out.resolve("META-INF/native-image/json77/" + root + "/reflect-config.json"));
        return Pattern.compile("\"name\": \"([^\"]+)\"").matcher(json).results().map(m -> m.group(1)).toList();
    }

    @Test
    void everythingReachableFromAnAnnotatedTypeIsListed() throws IOException {
        compile(false, "t/Order.java", """
                package t;
                import io.github.b077as.json.annotation.JsonReflect;
                import java.util.*;
                @JsonReflect
                public record Order(List<Line> lines, Map<String, Optional<Money>> totals, Shape shape, Status status,
                                    Line[] extra, Order parent) {
                    public record Line(String name) { }
                    public enum Status { OPEN }
                }
                """,
                "t/Money.java", "package t; public class Money extends Amount { private long cents; public Unit getUnit() { return null; } }",
                "t/Amount.java", "package t; public class Amount { private Currency currency; static Unused unused; }",
                "t/Currency.java", "package t; public class Currency { }",
                "t/Unit.java", "package t; public class Unit { }",
                "t/Unused.java", "package t; public class Unused { }",
                "t/Shape.java", "package t; public sealed interface Shape { record Circle(double r) implements Shape { } }");

        List<String> names = names("t.Order");

        assertEquals(List.of("t.Amount", "t.Currency", "t.Money", "t.Order", "t.Order$Line", "t.Order$Line[]", "t.Order$Status",
                "t.Shape", "t.Shape$Circle", "t.Unit"), names);
        assertFalse(names.contains("t.Unused"));
    }

    @Test
    void aNamedModuleThatHidesTheTypesIsWarned() throws IOException {
        compile(true, "module-info.java", "module app { requires io.github.b077as.json; }",
                "t/Note.java", "package t; @io.github.b077as.json.annotation.JsonReflect public record Note(String text) { }");
        assertTrue(warnings.toString().contains("opens t to io.github.b077as.json"), warnings.toString());
    }

    @Test
    void anOpenedPackageIsNotWarnedAbout() throws IOException {
        compile(true, "module-info.java", "module app { requires io.github.b077as.json; opens t to io.github.b077as.json; }",
                "t/Note.java", "package t; @io.github.b077as.json.annotation.JsonReflect record Note(String text) { }");
        assertFalse(warnings.toString().contains("cannot reflect"), warnings.toString());
    }
}
