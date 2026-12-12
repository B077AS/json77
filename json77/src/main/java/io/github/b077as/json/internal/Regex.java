package io.github.b077as.json.internal;

import io.github.b077as.json.JsonLimitException;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Regular expressions that are safe to run on untrusted text. */
public final class Regex {

    private static final int MAX_PATTERN_LENGTH = 1000;

    private Regex() {
    }

    /**
     * Runs a pattern with a step budget. {@code java.util.regex} backtracks, so patterns such as
     * {@code (a+)+$} can otherwise run for years on a few dozen characters.
     */
    public static boolean run(Pattern pattern, String text, boolean whole) {
        Budget guarded = new Budget(text, Math.max(1_000_000L, 200L * text.length()));
        try {
            return whole ? pattern.matcher(guarded).matches() : pattern.matcher(guarded).find();
        } catch (StackOverflowError e) {
            throw new JsonLimitException("regular expression is too expensive for this text");
        }
    }

    private static final class Budget implements CharSequence {
        private final String text;
        private long remaining;

        Budget(String text, long remaining) {
            this.text = text;
            this.remaining = remaining;
        }

        @Override
        public char charAt(int index) {
            if (--remaining < 0) {
                throw new JsonLimitException("regular expression is too expensive for this text");
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.substring(start, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** Translates an RFC 9485 I-Regexp; returns null if it is not one. */
    public static Pattern iregexp(String source) {
        if (source.length() > MAX_PATTERN_LENGTH) {
            return null;
        }
        try {
            IRegexp parser = new IRegexp(source);
            parser.alternation(0);
            return parser.position == source.length() ? Pattern.compile(parser.out.toString()) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static final class IRegexp {
        private final String source;
        private final StringBuilder out = new StringBuilder();
        private int position;

        IRegexp(String source) {
            this.source = source;
        }

        private int peek() {
            return position < source.length() ? source.charAt(position) : -1;
        }

        private static IllegalArgumentException invalid() {
            return new IllegalArgumentException("not an I-Regexp");
        }

        void alternation(int depth) {
            if (depth > 50) {
                throw invalid();
            }
            while (true) {
                while (peek() >= 0 && peek() != '|' && peek() != ')') {
                    atom(depth);
                    quantifier();
                }
                if (peek() != '|') {
                    return;
                }
                position++;
                out.append('|');
            }
        }

        private void atom(int depth) {
            int c = source.codePointAt(position);
            switch (c) {
                case '(' -> {
                    position++;
                    out.append("(?:");
                    alternation(depth + 1);
                    if (peek() != ')') {
                        throw invalid();
                    }
                    position++;
                    out.append(')');
                }
                case '.' -> {
                    position++;
                    out.append("[^\\n\\r]");
                }
                case '[' -> characterClass();
                case '\\' -> escape();
                case '*', '+', '?', '{', '}', ']' -> throw invalid();
                default -> {
                    position += Character.charCount(c);
                    literal(c);
                }
            }
        }

        private void literal(int codePoint) {
            if (codePoint < 128 && !Character.isLetterOrDigit(codePoint)) {
                out.append('\\');
            }
            out.appendCodePoint(codePoint);
        }

        private void quantifier() {
            int c = peek();
            if (c == '*' || c == '+' || c == '?') {
                out.append((char) c);
                position++;
            } else if (c == '{') {
                int close = source.indexOf('}', position);
                if (close < 0 || !source.substring(position + 1, close).matches("[0-9]{1,6}(,[0-9]{0,6})?")) {
                    throw invalid();
                }
                out.append(source, position, close + 1);
                position = close + 1;
            }
        }

        private void escape() {
            if (position + 1 >= source.length()) {
                throw invalid();
            }
            char next = source.charAt(position + 1);
            if (next == 'p' || next == 'P') {
                int close = source.indexOf('}', position);
                if (close < 0 || !source.substring(position + 2, close + 1).matches("\\{[LMNPZSC][a-z]?}")) {
                    throw invalid();
                }
                out.append(source, position, close + 1);
                position = close + 1;
                return;
            }
            if ("()*+-.?[\\]^nrt{|}".indexOf(next) < 0) {
                throw invalid();
            }
            out.append('\\').append(next);
            position += 2;
        }

        private void characterClass() {
            position++;
            out.append('[');
            if (peek() == '^') {
                position++;
                out.append('^');
            }
            boolean any = false;
            while (peek() != ']') {
                if (peek() < 0) {
                    throw invalid();
                }
                if (peek() == '-') {
                    // literal only at the very start or end
                    boolean atEnd = position + 1 < source.length() && source.charAt(position + 1) == ']';
                    if (any && !atEnd) {
                        throw invalid();
                    }
                    position++;
                    out.append("\\-");
                } else {
                    classCharacter();
                    if (peek() == '-' && position + 1 < source.length() && source.charAt(position + 1) != ']') {
                        position++;
                        out.append('-');
                        classCharacter();
                    }
                }
                any = true;
            }
            if (!any) {
                throw invalid();
            }
            position++;
            out.append(']');
        }

        private void classCharacter() {
            if (peek() == '\\') {
                escape();
                return;
            }
            int c = source.codePointAt(position);
            if (c == '[' || c == ']' || c == '-') {
                throw invalid();
            }
            position += Character.charCount(c);
            literal(c);
        }
    }

    /**
     * Compiles a JSON Schema {@code pattern} (ECMA-262 dialect). The differences that matter for
     * validation are handled; most importantly {@code $} means the true end of the text, so that
     * {@code ^[a-z]+$} does not accept a trailing newline as it would in Java.
     */
    public static Pattern ecma(String source) {
        StringBuilder out = new StringBuilder(source.length() + 16);
        boolean inClass = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if ((next == 'p' || next == 'P') && i + 2 < source.length() && source.charAt(i + 2) == '{') {
                    int close = source.indexOf('}', i);
                    if (close > 0) {
                        String name = source.substring(i + 3, close);
                        out.append('\\').append(next).append('{').append(category(name)).append('}');
                        i = close;
                        continue;
                    }
                }
                if (next == 's') {
                    out.append(inClass ? "\\s\\p{Z}\\x{FEFF}" : "[\\s\\p{Z}\\x{FEFF}]");
                } else if (next == 'S' && !inClass) {
                    out.append("[^\\s\\p{Z}\\x{FEFF}]");
                } else {
                    out.append(c).append(next);
                }
                i++;
            } else if (inClass) {
                if (c == ']') {
                    inClass = false;
                    out.append(']');
                } else if (c == '[' || c == '&' && i + 1 < source.length() && source.charAt(i + 1) == '&') {
                    out.append('\\').append(c);
                } else {
                    out.append(c);
                }
            } else if (c == '[') {
                if (source.startsWith("[^]", i)) {
                    out.append("[\\s\\S]");
                    i += 2;
                } else if (source.startsWith("[]", i)) {
                    out.append("(?!)");
                    i++;
                } else {
                    inClass = true;
                    out.append('[');
                    if (i + 1 < source.length() && source.charAt(i + 1) == '^') {
                        out.append('^');
                        i++;
                    }
                }
            } else if (c == '$') {
                out.append("(?![\\s\\S])");
            } else {
                out.append(c);
            }
        }
        try {
            return Pattern.compile(out.toString());
        } catch (PatternSyntaxException e) {
            throw new io.github.b077as.json.JsonException("invalid regular expression in schema", e);
        }
    }

    private static String category(String name) {
        return switch (name) {
            case "Letter" -> "L";
            case "Uppercase_Letter" -> "Lu";
            case "Lowercase_Letter" -> "Ll";
            case "Number" -> "N";
            case "Decimal_Number", "digit" -> "Nd";
            case "Punctuation", "punct" -> "P";
            case "Symbol" -> "S";
            case "Mark" -> "M";
            case "Separator" -> "Z";
            default -> name;
        };
    }
}
