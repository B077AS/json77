package io.github.b077as.json.stream;

import java.util.ArrayList;
import java.util.List;

/**
 * Lossless, error-tolerant tokenizer for tooling such as syntax highlighters, linters and
 * format-preserving editors. Every character of the input belongs to exactly one lexeme, comments
 * and whitespace included, and bad input yields {@link Type#ERROR} lexemes instead of an exception.
 *
 * <p>It does not validate. Use {@link JsonReader} to read data.
 */
public final class JsonLexer {

    public enum Type {
        BEGIN_OBJECT, END_OBJECT, BEGIN_ARRAY, END_ARRAY, COLON, COMMA,
        STRING, NUMBER, LITERAL, IDENTIFIER, COMMENT, WHITESPACE, ERROR
    }

    /** One token: {@code source.substring(start, end)} is {@link #text()}. */
    public record Lexeme(Type type, int start, int end, int line, int column, String text) {
    }

    private JsonLexer() {
    }

    public static List<Lexeme> tokenize(String source) {
        List<Lexeme> out = new ArrayList<>();
        int length = source.length();
        int line = 1;
        int lineStart = 0;
        int i = 0;
        while (i < length) {
            char c = source.charAt(i);
            int start = i;
            Type type;
            switch (c) {
                case '{' -> {
                    type = Type.BEGIN_OBJECT;
                    i++;
                }
                case '}' -> {
                    type = Type.END_OBJECT;
                    i++;
                }
                case '[' -> {
                    type = Type.BEGIN_ARRAY;
                    i++;
                }
                case ']' -> {
                    type = Type.END_ARRAY;
                    i++;
                }
                case ':' -> {
                    type = Type.COLON;
                    i++;
                }
                case ',' -> {
                    type = Type.COMMA;
                    i++;
                }
                case '"', '\'' -> {
                    i++;
                    type = Type.ERROR;
                    while (i < length) {
                        char d = source.charAt(i);
                        if (d == '\\' && i + 1 < length) {
                            i += 2;
                            continue;
                        }
                        if (d == c) {
                            i++;
                            type = Type.STRING;
                            break;
                        }
                        if (d == '\n' || d == '\r') {
                            break;
                        }
                        i++;
                    }
                }
                case '/' -> {
                    if (source.startsWith("//", i)) {
                        type = Type.COMMENT;
                        while (i < length && source.charAt(i) != '\n' && source.charAt(i) != '\r') {
                            i++;
                        }
                    } else if (source.startsWith("/*", i)) {
                        int close = source.indexOf("*/", i + 2);
                        type = close < 0 ? Type.ERROR : Type.COMMENT;
                        i = close < 0 ? length : close + 2;
                    } else {
                        type = Type.ERROR;
                        i++;
                    }
                }
                default -> {
                    if (Character.isWhitespace(c) || c == 0xFEFF || c == 0x00A0) {
                        type = Type.WHITESPACE;
                        while (i < length && (Character.isWhitespace(source.charAt(i))
                                || source.charAt(i) == 0xFEFF || source.charAt(i) == 0x00A0)) {
                            i++;
                        }
                    } else {
                        while (i < length && !isBoundary(source.charAt(i))) {
                            i++;
                        }
                        type = classify(source.substring(start, i));
                    }
                }
            }
            out.add(new Lexeme(type, start, i, line, start - lineStart + 1, source.substring(start, i)));
            for (int k = start; k < i; k++) {
                if (source.charAt(k) == '\n') {
                    line++;
                    lineStart = k + 1;
                }
            }
        }
        return out;
    }

    private static boolean isBoundary(char c) {
        return Character.isWhitespace(c) || "{}[]:,\"'/".indexOf(c) >= 0;
    }

    private static Type classify(String word) {
        if (word.equals("true") || word.equals("false") || word.equals("null")) {
            return Type.LITERAL;
        }
        char first = word.charAt(0);
        if (first >= '0' && first <= '9' || first == '-' || first == '+' || first == '.'
                || word.equals("NaN") || word.equals("Infinity")) {
            return Type.NUMBER;
        }
        return Character.isLetter(first) || first == '_' || first == '$' ? Type.IDENTIFIER : Type.ERROR;
    }
}
