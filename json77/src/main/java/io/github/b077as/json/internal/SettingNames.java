package io.github.b077as.json.internal;

import java.util.Locale;

/** How setting names and enum values written as text are compared: ignoring case, {@code -} and {@code _}. */
public final class SettingNames {

    private SettingNames() {
    }

    public static String normalize(String text) {
        return text.strip().replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    public static <E extends Enum<E>> E constant(String name, String value, E[] constants) {
        String wanted = normalize(value);
        for (E constant : constants) {
            if (normalize(constant.name()).equals(wanted)) {
                return constant;
            }
        }
        StringBuilder expected = new StringBuilder();
        for (E constant : constants) {
            expected.append(' ').append(constant.name());
        }
        throw new IllegalArgumentException("json setting " + name + ": expected one of" + expected);
    }

    public static boolean flag(String name, String value) {
        return switch (normalize(value)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("json setting " + name + ": expected true or false");
        };
    }

    public static long number(String name, String value) {
        try {
            return Long.parseLong(value.strip().replace("_", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("json setting " + name + ": expected a whole number");
        }
    }
}
