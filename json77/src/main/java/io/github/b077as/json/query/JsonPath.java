package io.github.b077as.json.query;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonBool;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.internal.Regex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * JSONPath as standardized in RFC 9535, including filters and the functions {@code length},
 * {@code count}, {@code match}, {@code search} and {@code value}.
 *
 * <pre>{@code
 * JsonPath.compile("$.store.book[?@.price < 10].title").select(document);
 * }</pre>
 *
 * Evaluation has a work budget, so a hostile query cannot run without bound.
 */
public final class JsonPath {

    private static final int MAX_QUERY_LENGTH = 4096;
    private static final int MAX_NESTING = 32;
    private static final long MAX_WORK = 5_000_000;
    private static final long MAX_INTEGER = (1L << 53) - 1;

    private final String source;
    private final List<Segment> segments;

    private JsonPath(String source, List<Segment> segments) {
        this.source = source;
        this.segments = segments;
    }

    public static JsonPath compile(String query) {
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new JsonLimitException("JSONPath query is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        Parser parser = new Parser(query);
        return new JsonPath(query, parser.query());
    }

    /**
     * The looser, older dialect that people type: the leading {@code $} may be left out, {@code =~}
     * matches a regular expression ({@code 're'} or {@code /re/i}), {@code .length} and
     * {@code .length()} give a size, names may contain characters such as {@code -}, and an existence
     * test of a value that is {@code false} is false.
     */
    public static JsonPath compileLenient(String query) {
        String path = query.strip();
        if (path.isEmpty()) {
            path = "$";
        } else if (!path.startsWith("$")) {
            path = path.startsWith("[") || path.startsWith(".") ? "$" + path : "$." + path;
        }
        if (path.length() > MAX_QUERY_LENGTH) {
            throw new JsonLimitException("JSONPath query is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        Parser parser = new Parser(path);
        parser.loose = true;
        return new JsonPath(path, parser.query());
    }

    /** Whether at most one value can match: names and indexes only. */
    public boolean isSingular() {
        return new Query(false, segments).singular();
    }

    /** One result with its normalized path, such as {@code $['store']['book'][0]}. */
    public record Match(String path, JsonValue value) {
    }

    public List<JsonValue> select(JsonValue root) {
        List<JsonValue> values = new ArrayList<>();
        for (Node node : run(segments, new Node(root, null, null), new Evaluation(root))) {
            values.add(node.value());
        }
        return values;
    }

    public Optional<JsonValue> first(JsonValue root) {
        List<JsonValue> values = select(root);
        return values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
    }

    public List<Match> matches(JsonValue root) {
        List<Match> matches = new ArrayList<>();
        for (Node node : run(segments, new Node(root, null, null), new Evaluation(root))) {
            matches.add(new Match(node.path(), node.value()));
        }
        return matches;
    }

    @Override
    public String toString() {
        return source;
    }

    // ------------------------------------------------------------------ evaluation

    private record Node(JsonValue value, Node parent, Object key) {

        String path() {
            ArrayDeque<Object> keys = new ArrayDeque<>();
            for (Node node = this; node.parent != null; node = node.parent) {
                keys.push(node.key);
            }
            StringBuilder out = new StringBuilder("$");
            for (Object segment : keys) {
                if (segment instanceof Integer index) {
                    out.append('[').append(index.intValue()).append(']');
                } else {
                    out.append("['");
                    escape((String) segment, out);
                    out.append("']");
                }
            }
            return out.toString();
        }

        private static void escape(String name, StringBuilder out) {
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                switch (c) {
                    case '\'' -> out.append("\\'");
                    case '\\' -> out.append("\\\\");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
        }
    }

    private static final class Evaluation {
        final JsonValue root;
        long work;

        Evaluation(JsonValue root) {
            this.root = root;
        }

        void spend() {
            if (++work > MAX_WORK) {
                throw new JsonLimitException("JSONPath evaluation exceeded its work budget");
            }
        }
    }

    /** {@code tight}: written without blanks inside the brackets, as singular queries require. */
    private record Segment(boolean descendant, List<Selector> selectors, boolean tight) {
    }

    private interface Selector {
        void select(Node node, List<Node> out, Evaluation evaluation);
    }

    private static List<Node> run(List<Segment> segments, Node start, Evaluation evaluation) {
        List<Node> current = List.of(start);
        for (Segment segment : segments) {
            List<Node> next = new ArrayList<>();
            for (Node node : current) {
                if (!segment.descendant()) {
                    apply(segment, node, next, evaluation);
                    continue;
                }
                // Pre-order walk without recursion.
                ArrayDeque<Node> pending = new ArrayDeque<>();
                pending.push(node);
                while (!pending.isEmpty()) {
                    Node visited = pending.pop();
                    apply(segment, visited, next, evaluation);
                    List<Node> children = children(visited);
                    for (int i = children.size() - 1; i >= 0; i--) {
                        evaluation.spend();
                        pending.push(children.get(i));
                    }
                }
            }
            current = next;
        }
        return current;
    }

    private static void apply(Segment segment, Node node, List<Node> out, Evaluation evaluation) {
        for (Selector selector : segment.selectors()) {
            evaluation.spend();
            int before = out.size();
            selector.select(node, out, evaluation);
            evaluation.work += out.size() - before;
        }
    }

    private static List<Node> children(Node node) {
        if (node.value() instanceof JsonObject object) {
            List<Node> children = new ArrayList<>(object.size());
            for (Map.Entry<String, JsonValue> entry : object) {
                children.add(new Node(entry.getValue(), node, entry.getKey()));
            }
            return children;
        }
        if (node.value() instanceof JsonArray array) {
            List<Node> children = new ArrayList<>(array.size());
            for (int i = 0; i < array.size(); i++) {
                children.add(new Node(array.get(i), node, i));
            }
            return children;
        }
        return List.of();
    }

    private static Selector name(String name) {
        return (node, out, evaluation) -> {
            if (node.value() instanceof JsonObject object) {
                object.opt(name).ifPresent(value -> out.add(new Node(value, node, name)));
            }
        };
    }

    /** {@code length()}: of an object, an array or a string. */
    private static Selector sizeOf() {
        return (node, out, evaluation) -> {
            JsonValue value = node.value();
            int size = value instanceof JsonObject object ? object.size()
                    : value instanceof JsonArray array ? array.size()
                    : value.kind() == JsonValue.Kind.STRING
                            ? value.asString().codePointCount(0, value.asString().length()) : -1;
            if (size >= 0) {
                out.add(new Node(JsonValue.of(size), node, "length"));
            }
        };
    }

    /** {@code .length}: a member of that name, or else the size of an array. */
    private static Selector memberOrArraySize(String word) {
        Selector member = name(word);
        return (node, out, evaluation) -> {
            if (node.value() instanceof JsonArray array) {
                out.add(new Node(JsonValue.of(array.size()), node, word));
            } else {
                member.select(node, out, evaluation);
            }
        };
    }

    private static Selector index(long index) {
        return (node, out, evaluation) -> {
            if (node.value() instanceof JsonArray array) {
                long actual = index >= 0 ? index : array.size() + index;
                if (actual >= 0 && actual < array.size()) {
                    out.add(new Node(array.get((int) actual), node, (int) actual));
                }
            }
        };
    }

    private static Selector slice(Long start, Long end, long step) {
        return (node, out, evaluation) -> {
            if (!(node.value() instanceof JsonArray array) || step == 0) {
                return;
            }
            long length = array.size();
            long from = start != null ? start : step > 0 ? 0 : length - 1;
            long to = end != null ? end : step > 0 ? length : -length - 1;
            from = from >= 0 ? from : length + from;
            to = to >= 0 ? to : length + to;
            if (step > 0) {
                long upper = Math.min(Math.max(to, 0), length);
                for (long i = Math.min(Math.max(from, 0), length); i < upper; i += step) {
                    out.add(new Node(array.get((int) i), node, (int) i));
                }
            } else {
                long lower = Math.min(Math.max(to, -1), length - 1);
                for (long i = Math.min(Math.max(from, -1), length - 1); i > lower; i += step) {
                    out.add(new Node(array.get((int) i), node, (int) i));
                }
            }
        };
    }

    private static Selector filter(Logical condition) {
        return (node, out, evaluation) -> {
            for (Node child : children(node)) {
                evaluation.spend();
                if (condition.test(child, evaluation)) {
                    out.add(child);
                }
            }
        };
    }

    // ------------------------------------------------------------------ filter expressions

    private interface Logical {
        boolean test(Node current, Evaluation evaluation);
    }

    /** Yields a value, or null for "Nothing". */
    private interface Operand {
        JsonValue get(Node current, Evaluation evaluation);
    }

    private record Query(boolean relative, List<Segment> segments) {
        List<Node> nodes(Node current, Evaluation evaluation) {
            Node start = relative ? current : new Node(evaluation.root, null, null);
            return run(segments, start, evaluation);
        }

        boolean singular() {
            return segments.stream().allMatch(s -> !s.descendant() && s.tight() && s.selectors().size() == 1
                    && s.selectors().get(0) instanceof Singular);
        }
    }

    /** Marks the selectors allowed in a singular query. */
    private record Singular(Selector delegate) implements Selector {
        @Override
        public void select(Node node, List<Node> out, Evaluation evaluation) {
            delegate.select(node, out, evaluation);
        }
    }

    private static boolean equal(JsonValue a, JsonValue b) {
        return a == null || b == null ? a == b : a.equals(b);
    }

    private static boolean less(JsonValue a, JsonValue b) {
        if (a instanceof JsonNumber x && b instanceof JsonNumber y) {
            return x.isFinite() && y.isFinite() && x.bigDecimalValue().compareTo(y.bigDecimalValue()) < 0;
        }
        if (a != null && b != null && a.kind() == JsonValue.Kind.STRING && b.kind() == JsonValue.Kind.STRING) {
            return compareCodePoints(a.asString(), b.asString()) < 0;
        }
        return false;
    }

    private static int compareCodePoints(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length()) {
            int x = a.codePointAt(i);
            int y = b.codePointAt(i);
            if (x != y) {
                return Integer.compare(x, y);
            }
            i += Character.charCount(x);
        }
        return Integer.compare(a.length(), b.length());
    }

    // ------------------------------------------------------------------ parser

    /** A parsed literal, query or function call, before we know how it is used. */
    private record Primary(JsonValue literal, Query query, Operand valueFunction, Logical logicalFunction) {

        Operand asOperand() {
            if (literal != null) {
                return (current, evaluation) -> literal;
            }
            if (valueFunction != null) {
                return valueFunction;
            }
            if (query != null && query.singular()) {
                return (current, evaluation) -> {
                    List<Node> nodes = query.nodes(current, evaluation);
                    return nodes.isEmpty() ? null : nodes.get(0).value();
                };
            }
            return null;
        }
    }

    private static final class Parser {
        private final String text;
        private int position;
        private int nesting;
        private boolean loose;
        /** Whether the bracketed selection just read had no blanks in it. */
        private boolean tight;

        Parser(String text) {
            this.text = text;
        }

        private JsonException error(String message) {
            return new JsonException("invalid JSONPath: " + message + " at position " + position);
        }

        private int peek() {
            return position < text.length() ? text.charAt(position) : -1;
        }

        private boolean eat(String token) {
            if (text.startsWith(token, position)) {
                position += token.length();
                return true;
            }
            return false;
        }

        private void expect(char c) {
            if (peek() != c) {
                throw error("expected '" + c + "'");
            }
            position++;
        }

        private void blank() {
            while (peek() == ' ' || peek() == '\t' || peek() == '\n' || peek() == '\r') {
                position++;
            }
        }

        List<Segment> query() {
            expect('$');
            List<Segment> segments = segments();
            if (position != text.length()) {
                throw error("unexpected character");
            }
            return segments;
        }

        private List<Segment> segments() {
            List<Segment> segments = new ArrayList<>();
            while (true) {
                int before = position;
                blank();
                if (eat("..")) {
                    List<Selector> selectors = peek() == '[' ? bracketed() : List.of(shorthand());
                    segments.add(new Segment(true, selectors, true));
                } else if (eat(".")) {
                    segments.add(new Segment(false, List.of(shorthand()), true));
                } else if (peek() == '[') {
                    List<Selector> selectors = bracketed();
                    segments.add(new Segment(false, selectors, tight));
                } else {
                    position = before;
                    return segments;
                }
            }
        }

        private static boolean nameStart(int c) {
            return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || c >= 0x80;
        }

        private Selector shorthand() {
            if (eat("*")) {
                return (node, out, evaluation) -> out.addAll(children(node));
            }
            if (loose) {
                return looseName();
            }
            int start = position;
            while (position < text.length()) {
                int c = text.codePointAt(position);
                boolean digit = c >= '0' && c <= '9';
                if (!(nameStart(c) || digit && position > start) || c >= 0xD800 && c <= 0xDFFF) {
                    break;
                }
                position += Character.charCount(c);
            }
            if (position == start) {
                throw error("expected a member name or '*'");
            }
            return new Singular(name(text.substring(start, position)));
        }

        private Selector looseName() {
            int start = position;
            while (position < text.length() && " \t\n\r.[])(=!<>&|,~".indexOf(text.charAt(position)) < 0) {
                position++;
            }
            if (position == start) {
                throw error("expected a member name or '*'");
            }
            String word = text.substring(start, position);
            if ((word.equals("length") || word.equals("size")) && eat("()")) {
                return new Singular(sizeOf());
            }
            return new Singular(word.equals("length") || word.equals("size") ? memberOrArraySize(word) : name(word));
        }

        private List<Selector> bracketed() {
            expect('[');
            List<Selector> selectors = new ArrayList<>();
            boolean unspaced = true;
            do {
                int before = position;
                blank();
                unspaced &= position == before;
                selectors.add(selector());
                before = position;
                blank();
                unspaced &= position == before;
            } while (eat(","));
            expect(']');
            // Set last: a filter selector parses nested brackets of its own.
            tight = unspaced;
            return selectors;
        }

        private Selector selector() {
            int c = peek();
            if (c == '\'' || c == '"') {
                return new Singular(name(string()));
            }
            if (eat("*")) {
                return (node, out, evaluation) -> out.addAll(children(node));
            }
            if (eat("?")) {
                blank();
                return filter(or());
            }
            Long start = c == '-' || c >= '0' && c <= '9' ? integer() : null;
            int before = position;
            blank();
            if (!eat(":")) {
                position = before;
                if (start == null) {
                    throw error("expected a selector");
                }
                return new Singular(index(start));
            }
            blank();
            Long end = peek() == '-' || peek() >= '0' && peek() <= '9' ? integer() : null;
            blank();
            Long step = null;
            if (eat(":")) {
                blank();
                step = peek() == '-' || peek() >= '0' && peek() <= '9' ? integer() : null;
            }
            return slice(start, end, step == null ? 1 : step);
        }

        private long integer() {
            int start = position;
            eat("-");
            int digits = position;
            while (peek() >= '0' && peek() <= '9') {
                position++;
            }
            int length = position - digits;
            if (length == 0 || length > 16 || text.charAt(digits) == '0' && (length > 1 || digits > start)) {
                throw error("invalid integer");
            }
            long value = Long.parseLong(text.substring(start, position));
            if (value > MAX_INTEGER || value < -MAX_INTEGER) {
                throw error("integer is out of range");
            }
            return value;
        }

        private String string() {
            char quote = text.charAt(position++);
            StringBuilder out = new StringBuilder();
            while (true) {
                if (position >= text.length()) {
                    throw error("unterminated string");
                }
                char c = text.charAt(position++);
                if (c == quote) {
                    return out.toString();
                }
                if (c == '\\') {
                    int escape = peek();
                    position++;
                    switch (escape) {
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case '/', '\\' -> out.append((char) escape);
                        case 'u' -> {
                            char unit = hex();
                            if (Character.isLowSurrogate(unit)) {
                                throw error("unpaired surrogate");
                            }
                            out.append(unit);
                            if (Character.isHighSurrogate(unit)) {
                                if (!eat("\\u")) {
                                    throw error("unpaired surrogate");
                                }
                                char low = hex();
                                if (!Character.isLowSurrogate(low)) {
                                    throw error("unpaired surrogate");
                                }
                                out.append(low);
                            }
                        }
                        default -> {
                            if (escape != quote) {
                                throw error("invalid escape");
                            }
                            out.append(quote);
                        }
                    }
                } else if (c < 0x20) {
                    throw error("control character in string");
                } else {
                    out.append(c);
                }
            }
        }

        private char hex() {
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int c = peek();
                int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10
                        : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
                if (digit < 0) {
                    throw error("invalid unicode escape");
                }
                value = value * 16 + digit;
                position++;
            }
            return (char) value;
        }

        private Logical or() {
            if (++nesting > MAX_NESTING) {
                throw error("expression is nested too deeply");
            }
            Logical result = and();
            while (true) {
                int before = position;
                blank();
                if (!eat("||")) {
                    position = before;
                    nesting--;
                    return result;
                }
                blank();
                Logical left = result;
                Logical right = and();
                result = (current, evaluation) -> left.test(current, evaluation) || right.test(current, evaluation);
            }
        }

        private Logical and() {
            Logical result = basic();
            while (true) {
                int before = position;
                blank();
                if (!eat("&&")) {
                    position = before;
                    return result;
                }
                blank();
                Logical left = result;
                Logical right = basic();
                result = (current, evaluation) -> left.test(current, evaluation) && right.test(current, evaluation);
            }
        }

        private Logical negate(Logical inner) {
            return (current, evaluation) -> !inner.test(current, evaluation);
        }

        private Logical parenthesized() {
            expect('(');
            blank();
            Logical inner = or();
            blank();
            expect(')');
            return inner;
        }

        private Logical basic() {
            if (eat("!")) {
                blank();
                return negate(peek() == '(' ? parenthesized() : test(primary()));
            }
            if (peek() == '(') {
                return parenthesized();
            }
            Primary left = primary();
            int before = position;
            blank();
            if (loose && eat("=~")) {
                blank();
                return matching(left, regexLiteral());
            }
            String operator = null;
            for (String candidate : new String[] {"==", "!=", "<=", ">=", "<", ">"}) {
                if (eat(candidate)) {
                    operator = candidate;
                    break;
                }
            }
            if (operator == null) {
                position = before;
                return test(left);
            }
            blank();
            Operand a = left.asOperand();
            Operand b = primary().asOperand();
            if (a == null || b == null) {
                throw error("only literals, singular queries and value functions can be compared");
            }
            String op = operator;
            return (current, evaluation) -> {
                evaluation.spend();
                JsonValue x = a.get(current, evaluation);
                JsonValue y = b.get(current, evaluation);
                return switch (op) {
                    case "==" -> equal(x, y);
                    case "!=" -> !equal(x, y);
                    case "<" -> less(x, y);
                    case ">" -> less(y, x);
                    case "<=" -> less(x, y) || equal(x, y);
                    default -> less(y, x) || equal(x, y);
                };
            };
        }

        /** {@code 're'} or {@code /re/flags}; an invalid expression matches nothing. */
        private Pattern regexLiteral() {
            String source;
            int flags = 0;
            if (eat("/")) {
                int start = position;
                while (position < text.length() && text.charAt(position) != '/') {
                    position += text.charAt(position) == '\\' ? 2 : 1;
                }
                if (position >= text.length()) {
                    throw error("unterminated regular expression");
                }
                source = text.substring(start, position++);
                while (position < text.length() && Character.isLetter(text.charAt(position))) {
                    flags |= text.charAt(position++) == 'i' ? Pattern.CASE_INSENSITIVE : 0;
                }
            } else if (peek() == '\'' || peek() == '"') {
                source = string();
            } else {
                throw error("expected a regular expression");
            }
            try {
                return source.length() > 1000 ? null : Pattern.compile(source, flags);
            } catch (java.util.regex.PatternSyntaxException e) {
                return null;
            }
        }

        private Logical matching(Primary left, Pattern pattern) {
            Operand subject = operand(left);
            return (current, evaluation) -> {
                JsonValue value = subject.get(current, evaluation);
                return pattern != null && value != null && value.kind() == JsonValue.Kind.STRING
                        && Regex.run(pattern, value.asString(), false);
            };
        }

        private Logical test(Primary primary) {
            if (primary.query() != null) {
                Query query = primary.query();
                if (!loose) {
                    return (current, evaluation) -> !query.nodes(current, evaluation).isEmpty();
                }
                return (current, evaluation) -> {
                    List<Node> found = query.nodes(current, evaluation);
                    return !found.isEmpty() && !(found.size() == 1 && found.get(0).value() == JsonBool.FALSE);
                };
            }
            if (primary.logicalFunction() != null) {
                return primary.logicalFunction();
            }
            throw error("a literal or value cannot be used as a condition");
        }

        private Primary primary() {
            int c = peek();
            if (c == '@' || c == '$') {
                position++;
                return new Primary(null, new Query(c == '@', segments()), null, null);
            }
            if (c == '\'' || c == '"') {
                return literal(JsonValue.of(string()));
            }
            if (c == '-' || c >= '0' && c <= '9') {
                return literal(number());
            }
            int start = position;
            while (peek() >= 'a' && peek() <= 'z' || position > start && (peek() == '_' || peek() >= '0' && peek() <= '9')) {
                position++;
            }
            String word = text.substring(start, position);
            if (word.isEmpty()) {
                throw error("expected a value or query");
            }
            if (peek() != '(') {
                return switch (word) {
                    case "true" -> literal(JsonValue.of(true));
                    case "false" -> literal(JsonValue.of(false));
                    case "null" -> literal(JsonValue.ofNull());
                    default -> throw error("unknown word");
                };
            }
            return function(word);
        }

        private static Primary literal(JsonValue value) {
            return new Primary(value, null, null, null);
        }

        private JsonValue number() {
            int start = position;
            while (peek() >= 0 && "0123456789+-.eE".indexOf(peek()) >= 0) {
                position++;
            }
            String word = text.substring(start, position);
            if (word.length() > 100 || !JsonNumber.isJsonNumber(word)) {
                throw error("invalid number");
            }
            int e = Math.max(word.indexOf('e'), word.indexOf('E'));
            if (e >= 0 && word.length() - e > 6) {
                throw error("exponent is out of range");
            }
            return JsonNumber.parse(word);
        }

        private Primary function(String name) {
            expect('(');
            if (++nesting > MAX_NESTING) {
                throw error("expression is nested too deeply");
            }
            List<Primary> arguments = new ArrayList<>();
            blank();
            if (peek() != ')') {
                do {
                    blank();
                    arguments.add(primary());
                    blank();
                } while (eat(","));
            }
            expect(')');
            nesting--;
            int expected = name.equals("match") || name.equals("search") ? 2 : 1;
            if (arguments.size() != expected) {
                throw error("wrong number of arguments");
            }
            return switch (name) {
                case "length" -> {
                    Operand argument = operand(arguments.get(0));
                    yield new Primary(null, null, (current, evaluation) -> {
                        JsonValue value = argument.get(current, evaluation);
                        if (value instanceof JsonObject object) {
                            return JsonValue.of(object.size());
                        }
                        if (value instanceof JsonArray array) {
                            return JsonValue.of(array.size());
                        }
                        if (value != null && value.kind() == JsonValue.Kind.STRING) {
                            String s = value.asString();
                            return JsonValue.of(s.codePointCount(0, s.length()));
                        }
                        return null;
                    }, null);
                }
                case "count" -> {
                    Query query = nodes(arguments.get(0));
                    yield new Primary(null, null,
                            (current, evaluation) -> JsonValue.of(query.nodes(current, evaluation).size()), null);
                }
                case "value" -> {
                    Query query = nodes(arguments.get(0));
                    yield new Primary(null, null, (current, evaluation) -> {
                        List<Node> found = query.nodes(current, evaluation);
                        return found.size() == 1 ? found.get(0).value() : null;
                    }, null);
                }
                case "match", "search" -> new Primary(null, null, null,
                        regex(operand(arguments.get(0)), operand(arguments.get(1)), name.equals("match")));
                default -> throw error("unknown function");
            };
        }

        private static Logical regex(Operand subject, Operand expression, boolean whole) {
            String[] cachedSource = new String[1];
            Pattern[] cached = new Pattern[1];
            return (current, evaluation) -> {
                JsonValue s = subject.get(current, evaluation);
                JsonValue e = expression.get(current, evaluation);
                if (s == null || e == null || s.kind() != JsonValue.Kind.STRING
                        || e.kind() != JsonValue.Kind.STRING) {
                    return false;
                }
                Pattern pattern;
                // The compiled query may be shared between threads.
                synchronized (cached) {
                    if (!e.asString().equals(cachedSource[0])) {
                        cached[0] = Regex.iregexp(e.asString());
                        cachedSource[0] = e.asString();
                    }
                    pattern = cached[0];
                }
                return pattern != null && Regex.run(pattern, s.asString(), whole);
            };
        }

        private Operand operand(Primary primary) {
            Operand operand = primary.asOperand();
            if (operand == null) {
                throw error("this argument must be a single value");
            }
            return operand;
        }

        private Query nodes(Primary primary) {
            if (primary.query() == null) {
                throw error("this argument must be a query");
            }
            return primary.query();
        }
    }
}
