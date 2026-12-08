package costestimator.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Splits the query text into tokens. Keywords and identifiers are case-insensitive.
 */
public final class Lexer {

    private static final Map<String, TokenType> KEYWORDS = Map.ofEntries(
            Map.entry("select", TokenType.SELECT),
            Map.entry("from", TokenType.FROM),
            Map.entry("where", TokenType.WHERE),
            Map.entry("and", TokenType.AND),
            Map.entry("or", TokenType.OR),
            Map.entry("not", TokenType.NOT),
            Map.entry("join", TokenType.JOIN),
            Map.entry("inner", TokenType.INNER),
            Map.entry("on", TokenType.ON),
            Map.entry("as", TokenType.AS),
            Map.entry("order", TokenType.ORDER),
            Map.entry("by", TokenType.BY),
            Map.entry("asc", TokenType.ASC),
            Map.entry("desc", TokenType.DESC),
            Map.entry("group", TokenType.GROUP),
            Map.entry("having", TokenType.HAVING),
            Map.entry("left", TokenType.LEFT),
            Map.entry("right", TokenType.RIGHT),
            Map.entry("full", TokenType.FULL),
            Map.entry("outer", TokenType.OUTER),
            Map.entry("union", TokenType.UNION),
            Map.entry("distinct", TokenType.DISTINCT),
            Map.entry("in", TokenType.IN),
            Map.entry("like", TokenType.LIKE),
            Map.entry("between", TokenType.BETWEEN),
            Map.entry("is", TokenType.IS),
            Map.entry("null", TokenType.NULL));

    private final String query;
    private int pos;

    public Lexer(String query) {
        this.query = query;
    }

    public List<Token> tokenize() {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            skipWhitespaceAndComments();
            if (pos >= query.length()) {
                tokens.add(new Token(TokenType.EOF, "", pos));
                return tokens;
            }
            tokens.add(next());
        }
    }

    private Token next() {
        int start = pos;
        char c = query.charAt(pos);

        if (Character.isLetter(c) || c == '_') {
            while (pos < query.length()
                    && (Character.isLetterOrDigit(query.charAt(pos)) || query.charAt(pos) == '_')) {
                pos++;
            }
            String word = query.substring(start, pos);
            TokenType keyword = KEYWORDS.get(word.toLowerCase(Locale.ROOT));
            if (keyword != null) {
                return new Token(keyword, word.toUpperCase(Locale.ROOT), start);
            }
            return new Token(TokenType.IDENTIFIER, word.toLowerCase(Locale.ROOT), start);
        }

        if (Character.isDigit(c) || (c == '-' && pos + 1 < query.length()
                && Character.isDigit(query.charAt(pos + 1)))) {
            pos++;
            boolean seenDot = false;
            while (pos < query.length()) {
                char d = query.charAt(pos);
                if (Character.isDigit(d)) {
                    pos++;
                } else if (d == '.' && !seenDot && pos + 1 < query.length()
                        && Character.isDigit(query.charAt(pos + 1))) {
                    seenDot = true;
                    pos++;
                } else {
                    break;
                }
            }
            if (pos < query.length() && Character.isLetter(query.charAt(pos))) {
                throw new SqlSyntaxException("Invalid number '" + query.substring(start, pos + 1) + "'",
                        query, start);
            }
            return new Token(TokenType.NUMBER, query.substring(start, pos), start);
        }

        if (c == '\'') {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < query.length()) {
                char d = query.charAt(pos);
                if (d == '\'') {
                    if (pos + 1 < query.length() && query.charAt(pos + 1) == '\'') {
                        sb.append('\''); // '' is an escaped quote
                        pos += 2;
                        continue;
                    }
                    pos++;
                    return new Token(TokenType.STRING, sb.toString(), start);
                }
                sb.append(d);
                pos++;
            }
            throw new SqlSyntaxException("Unterminated string literal", query, start);
        }

        pos++;
        switch (c) {
            case ',': return new Token(TokenType.COMMA, ",", start);
            case '.': return new Token(TokenType.DOT, ".", start);
            case '*': return new Token(TokenType.STAR, "*", start);
            case ';': return new Token(TokenType.SEMICOLON, ";", start);
            case '(': return new Token(TokenType.LPAREN, "(", start);
            case ')': return new Token(TokenType.RPAREN, ")", start);
            case '=': return new Token(TokenType.EQ, "=", start);
            case '<':
                if (match('=')) {
                    return new Token(TokenType.LE, "<=", start);
                }
                if (match('>')) {
                    return new Token(TokenType.NE, "<>", start);
                }
                return new Token(TokenType.LT, "<", start);
            case '>':
                if (match('=')) {
                    return new Token(TokenType.GE, ">=", start);
                }
                return new Token(TokenType.GT, ">", start);
            case '!':
                if (match('=')) {
                    return new Token(TokenType.NE, "!=", start);
                }
                break;
            case '"':
                throw new SqlSyntaxException("Use single quotes for string literals, e.g. 'Belgrade'",
                        query, start);
            default:
                break;
        }
        throw new SqlSyntaxException("Unexpected character '" + c + "'", query, start);
    }

    private boolean match(char expected) {
        if (pos < query.length() && query.charAt(pos) == expected) {
            pos++;
            return true;
        }
        return false;
    }

    private void skipWhitespaceAndComments() {
        while (pos < query.length()) {
            char c = query.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
            } else if (c == '-' && pos + 1 < query.length() && query.charAt(pos + 1) == '-') {
                while (pos < query.length() && query.charAt(pos) != '\n') {
                    pos++;
                }
            } else {
                return;
            }
        }
    }
}
