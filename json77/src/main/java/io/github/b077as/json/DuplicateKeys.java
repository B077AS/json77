package io.github.b077as.json;

/**
 * What to do when an object names the same member twice. Parsers disagree here, and attackers use
 * that disagreement to smuggle values past one service into another, so the default is to reject.
 */
public enum DuplicateKeys {
    REJECT,
    FIRST_WINS,
    LAST_WINS
}
