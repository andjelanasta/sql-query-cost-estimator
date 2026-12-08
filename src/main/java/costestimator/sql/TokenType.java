package costestimator.sql;

/** Token categories produced by the {@link Lexer}. */
public enum TokenType {
    // keywords
    SELECT, FROM, WHERE, AND, OR, NOT, JOIN, INNER, ON, AS, ORDER, BY, ASC, DESC,
    GROUP, HAVING, LEFT, RIGHT, FULL, OUTER, UNION, DISTINCT, IN, LIKE, BETWEEN, IS, NULL,

    // values
    IDENTIFIER, NUMBER, STRING,

    // punctuation and operators
    COMMA, DOT, STAR, SEMICOLON, LPAREN, RPAREN,
    EQ, NE, LT, LE, GT, GE,

    EOF;

    public boolean isComparison() {
        return this == EQ || this == NE || this == LT || this == LE || this == GT || this == GE;
    }
}
