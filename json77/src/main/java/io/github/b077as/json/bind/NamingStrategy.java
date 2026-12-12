package io.github.b077as.json.bind;

import java.util.Locale;

/** How Java names (camelCase) become JSON names. */
public enum NamingStrategy {
    AS_IS,
    SNAKE_CASE,
    SCREAMING_SNAKE_CASE,
    KEBAB_CASE,
    PASCAL_CASE,
    LOWER_CASE;

    public String translate(String name) {
        return switch (this) {
            case AS_IS -> name;
            case SNAKE_CASE -> separate(name, '_').toLowerCase(Locale.ROOT);
            case SCREAMING_SNAKE_CASE -> separate(name, '_').toUpperCase(Locale.ROOT);
            case KEBAB_CASE -> separate(name, '-').toLowerCase(Locale.ROOT);
            case PASCAL_CASE -> name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
            case LOWER_CASE -> name.toLowerCase(Locale.ROOT);
        };
    }

    /** {@code userID -> user_ID}, {@code HTTPServer -> HTTP_Server}. */
    private static String separate(String name, char separator) {
        StringBuilder out = new StringBuilder(name.length() + 4);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i > 0 && Character.isUpperCase(c)) {
                char previous = name.charAt(i - 1);
                boolean afterWord = Character.isLowerCase(previous) || Character.isDigit(previous);
                boolean endOfAcronym = Character.isUpperCase(previous) && i + 1 < name.length()
                        && Character.isLowerCase(name.charAt(i + 1));
                if (afterWord || endOfAcronym) {
                    out.append(separator);
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
