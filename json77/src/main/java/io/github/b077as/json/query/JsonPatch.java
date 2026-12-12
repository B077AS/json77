package io.github.b077as.json.query;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.Limits;

import java.util.ArrayDeque;
import java.util.Map;

/**
 * JSON Patch (RFC 6902), JSON Merge Patch (RFC 7386) and diff. None of these modify their arguments:
 * a patch either applies completely or not at all.
 *
 * <p>A patch is often untrusted input, and repeated {@code copy} operations can double a document
 * each time, so the size of the result is bounded.
 */
public final class JsonPatch {

    private static final int MAX_OPERATIONS = 10_000;
    private static final long MAX_NODES = 1_000_000;
    private static final int MAX_DEPTH = Limits.HARD_MAX_DEPTH / 2;

    private JsonPatch() {
    }

    public static JsonValue apply(JsonValue document, JsonValue patch) {
        JsonArray operations = patch.asArray();
        if (operations.size() > MAX_OPERATIONS) {
            throw new JsonLimitException("more than " + MAX_OPERATIONS + " patch operations");
        }
        JsonValue result = document.deepCopy();
        long nodes = measure(result, 0);
        for (JsonValue item : operations) {
            JsonObject operation = item.asObject();
            String name = operation.getString("op");
            JsonPointer path = JsonPointer.parse(operation.getString("path"));
            boolean whole = path.tokens().isEmpty();
            switch (name) {
                case "add", "replace" -> {
                    JsonValue value = operation.get("value");
                    nodes = grow(nodes, measure(value, path.tokens().size()));
                    if (name.equals("replace")) {
                        existing(result, path);
                    }
                    if (whole) {
                        result = value.deepCopy();
                    } else if (name.equals("replace")) {
                        path.set(result, value.deepCopy());
                    } else {
                        path.add(result, value.deepCopy());
                    }
                }
                case "remove" -> path.remove(result);
                case "move" -> {
                    JsonPointer from = JsonPointer.parse(operation.getString("from"));
                    if (from.isProperPrefixOf(path)) {
                        throw new JsonException("cannot move a value into itself");
                    }
                    if (!from.equals(path)) {
                        JsonValue value = existing(result, from);
                        measure(value, path.tokens().size());
                        from.remove(result);
                        if (whole) {
                            result = value;
                        } else {
                            path.add(result, value);
                        }
                    } else {
                        existing(result, from);
                    }
                }
                case "copy" -> {
                    JsonValue value = existing(result, JsonPointer.parse(operation.getString("from")));
                    nodes = grow(nodes, measure(value, path.tokens().size()));
                    JsonValue copy = value.deepCopy();
                    if (whole) {
                        result = copy;
                    } else {
                        path.add(result, copy);
                    }
                }
                case "test" -> {
                    if (!existing(result, path).equals(operation.get("value"))) {
                        throw new JsonException("patch test failed");
                    }
                }
                default -> throw new JsonException("unknown patch operation");
            }
        }
        return result;
    }

    private static JsonValue existing(JsonValue document, JsonPointer path) {
        return path.find(document).orElseThrow(() -> new JsonException("the patch path does not exist"));
    }

    private static long grow(long total, long added) {
        if (total + added > MAX_NODES) {
            throw new JsonLimitException("the patched document would have more than " + MAX_NODES + " values");
        }
        return total + added;
    }

    /** Counts values without recursion, and bounds the depth they would end up at. */
    private static long measure(JsonValue root, int baseDepth) {
        record Level(JsonValue value, int depth) {
        }
        ArrayDeque<Level> pending = new ArrayDeque<>();
        pending.push(new Level(root, baseDepth));
        long count = 0;
        while (!pending.isEmpty()) {
            Level level = pending.pop();
            if (++count > MAX_NODES) {
                throw new JsonLimitException("the document has more than " + MAX_NODES + " values");
            }
            if (level.depth() > MAX_DEPTH) {
                throw new JsonLimitException("the document would be nested deeper than " + MAX_DEPTH);
            }
            if (level.value() instanceof JsonObject object) {
                for (Map.Entry<String, JsonValue> entry : object) {
                    pending.push(new Level(entry.getValue(), level.depth() + 1));
                }
            } else if (level.value() instanceof JsonArray array) {
                for (JsonValue item : array) {
                    pending.push(new Level(item, level.depth() + 1));
                }
            }
        }
        return count;
    }

    /** RFC 7386: members in the patch replace those in the target; {@code null} removes. */
    public static JsonValue merge(JsonValue target, JsonValue patch) {
        measure(target, 0);
        measure(patch, 0);
        return mergeInto(target, patch);
    }

    private static JsonValue mergeInto(JsonValue target, JsonValue patch) {
        if (!(patch instanceof JsonObject changes)) {
            return patch.deepCopy();
        }
        JsonObject result = target instanceof JsonObject object ? object.deepCopy() : new JsonObject();
        for (Map.Entry<String, JsonValue> entry : changes) {
            String name = entry.getKey();
            if (entry.getValue().isNull()) {
                result.remove(name);
            } else {
                result.put(name, mergeInto(result.opt(name).orElse(null), entry.getValue()));
            }
        }
        return result;
    }

    /** A patch that turns {@code from} into {@code to}: {@code apply(from, diff(from, to))} equals {@code to}. */
    public static JsonArray diff(JsonValue from, JsonValue to) {
        measure(from, 0);
        measure(to, 0);
        JsonArray operations = new JsonArray();
        diff("", from, to, operations);
        return operations;
    }

    private static void diff(String path, JsonValue from, JsonValue to, JsonArray operations) {
        if (from.equals(to)) {
            return;
        }
        if (from instanceof JsonObject a && to instanceof JsonObject b) {
            for (String name : a.names()) {
                if (!b.has(name)) {
                    operations.add(operation("remove", path + "/" + JsonPointer.escape(name)));
                }
            }
            for (Map.Entry<String, JsonValue> entry : b) {
                String child = path + "/" + JsonPointer.escape(entry.getKey());
                if (a.has(entry.getKey())) {
                    diff(child, a.get(entry.getKey()), entry.getValue(), operations);
                } else {
                    operations.add(operation("add", child).put("value", entry.getValue().deepCopy()));
                }
            }
        } else if (from instanceof JsonArray a && to instanceof JsonArray b) {
            int shared = Math.min(a.size(), b.size());
            for (int i = 0; i < shared; i++) {
                diff(path + "/" + i, a.get(i), b.get(i), operations);
            }
            for (int i = a.size() - 1; i >= shared; i--) {
                operations.add(operation("remove", path + "/" + i));
            }
            for (int i = shared; i < b.size(); i++) {
                operations.add(operation("add", path + "/-").put("value", b.get(i).deepCopy()));
            }
        } else {
            operations.add(operation("replace", path).put("value", to.deepCopy()));
        }
    }

    private static JsonObject operation(String op, String path) {
        return new JsonObject().put("op", op).put("path", path);
    }
}
